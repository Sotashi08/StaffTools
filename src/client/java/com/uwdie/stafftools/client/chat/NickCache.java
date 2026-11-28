package com.uwdie.stafftools.client.chat;

import com.uwdie.stafftools.client.player.PlayerContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Local memory of every nick the mod has ever seen in this session:
 * the current tab list plus everything resolved from chat, hover
 * tooltips and command click-events.
 *
 * The vanilla tab list only knows ONLINE players, so a punishment aimed
 * at somebody who left two minutes ago would not resolve at all — this
 * cache makes it resolve anyway (offline-mode UUID derived from the nick).
 */
public final class NickCache {

    private static final NickCache INSTANCE =
            new NickCache();

    /** Insertion ordered: the newest nick wins on a cap. */
    private final Map<String, CachedNick> nicks =
            new LinkedHashMap<>();

    /** Maximum entries before LRU eviction. */
    private static final int MAX_ENTRIES = 600;

    /** Entries not accessed for this long are considered stale (1 hour). */
    private static final long STALE_THRESHOLD_MS = 60 * 60 * 1000L;

    /** Minimum interval between automatic cleanups (5 minutes). */
    private static final long CLEANUP_INTERVAL_MS = 5 * 60 * 1000L;

    private long lastCleanupAt = 0;

    /** Nicks marked as ignored (from stdb output) — not logged to DB. */
    private final java.util.Set<String> ignored =
            java.util.Collections.synchronizedSet(
                    new java.util.HashSet<>());

    private NickCache() {
    }

    public static NickCache get() {
        return INSTANCE;
    }

    /** Marks a nick as ignored (no DB/audit logging) but keeps it
     *  resolvable so the actions popup still works. */
    public void markIgnored(String name) {

        if (name == null || name.isBlank()) {
            return;
        }

        ignored.add(name.toLowerCase());

        // add to cache so click-to-popup resolves, but skip DB write
        String key = name.toLowerCase();

        if (!nicks.containsKey(key)) {
            nicks.put(
                    key,
                    new CachedNick(
                            new PlayerContext(name, offlineUuid(name))));
        }
    }

    /** True if the nick is marked as ignored. */
    public boolean isIgnored(String name) {
        return name != null && ignored.contains(name.toLowerCase());
    }

    /** Drops everything remembered from the current server session. */
    public void clear() {
        nicks.clear();
        lastCleanupAt = 0;
    }

    /** Entry with last-access timestamp for stale cleanup. */
    private static final class CachedNick {
        final PlayerContext player;
        long lastAccessed;

        CachedNick(PlayerContext player) {
            this.player = player;
            this.lastAccessed = System.currentTimeMillis();
        }

        void touch() {
            this.lastAccessed = System.currentTimeMillis();
        }
    }

    public void remember(String name) {

        if (name == null || name.isBlank()) {
            return;
        }

        // skip NPC / placeholder names that start with special chars
        // (e.g. "#123", "%npc") — real Minecraft nicks start with a letter
        if (!isValidNick(name)) {
            return;
        }

        // skip nicks marked as ignored (from stdb output)
        if (isIgnored(name)) {
            return;
        }

        String key = name.toLowerCase();

        CachedNick existing = nicks.get(key);
        if (existing != null) {
            existing.touch();
            return;
        }

        nicks.put(
                key,
                new CachedNick(new PlayerContext(name, offlineUuid(name)))
        );

        // persist to DB for cross-session autocomplete
        com.uwdie.stafftools.client.db.Database db =
                com.uwdie.stafftools.client.db.Database.get();

        if (db != null) {
            db.upsertNick(
                    name,
                    offlineUuid(name).toString(),
                    com.uwdie.stafftools.client.punishment
                            .PunishmentHistory.currentServerKey());
        }

        if (nicks.size() > MAX_ENTRIES) {
            evictOldest();
        }

        maybeCleanup();
    }

    public void remember(PlayerContext player) {

        if (player == null || player.name() == null) {
            return;
        }

        String name = player.name();

        if (name.isBlank() || !isValidNick(name)) {
            return;
        }

        if (isIgnored(name)) {
            return;
        }

        String key = name.toLowerCase();
        CachedNick existing = nicks.get(key);

        if (existing != null) {
            // The nick is already known. Upgrade a placeholder
            // (offline-UUID) entry to the authoritative online player
            // so a stale cache row can never resolve to the wrong
            // account. A real tab-list entry always wins.
            if (existing.player.uuid() == null
                    || !existing.player.uuid()
                            .equals(player.uuid())) {
                nicks.put(key, new CachedNick(player));
            } else {
                existing.touch();
            }
            return;
        }

        remember(name);
    }

    /** Takes a snapshot of everyone currently in the tab list. */
    public void refreshFromTabList() {

        var handler = MinecraftClient.getInstance()
                .getNetworkHandler();

        if (handler == null) {
            return;
        }

        for (PlayerListEntry entry : handler.getPlayerList()) {

            String name = entry.getProfile().name();

            if (name != null) {
                remember(name);
            }
        }
    }

    /** True once the DB has been loaded into the in-memory cache. */
    private boolean loadedFromDb;

    /**
     * Loads every nick stored in the database into the in-memory cache.
     * Called lazily on first use so the hot path stays fast.
     */
    public void loadFromDatabase() {
        loadFromDatabase(false);
    }

    /** Same, but {@code force} re-reads even if already loaded. */
    public void loadFromDatabase(boolean force) {

        if (loadedFromDb && !force) {
            return;
        }

        loadedFromDb = true;

        com.uwdie.stafftools.client.db.Database db =
                com.uwdie.stafftools.client.db.Database.get();

        if (db == null) {
            return;
        }

        for (String name : db.allNicks()) {

            if (name == null || name.isBlank()) {
                continue;
            }

            String key = name.toLowerCase();

            if (!nicks.containsKey(key)) {
                nicks.put(
                        key,
                        new CachedNick(
                                new PlayerContext(name, offlineUuid(name)))
                );
            }
            // If the nick is already cached (e.g. from the live tab
            // list with a real UUID), keep that entry: the DB row only
            // carries an offline UUID and must never downgrade it.
        }
    }

    /** All nicks known to the mod (cache + DB), for autocomplete. */
    public List<String> allKnownNicks() {

        loadFromDatabase();

        List<String> out = new ArrayList<>(nicks.size());

        for (CachedNick cached : nicks.values()) {
            out.add(cached.player.name());
        }

        return out;
    }

    /** Exact, case-insensitive lookup. */
    public Optional<PlayerContext> resolve(String name) {

        if (name == null || name.isBlank()) {
            return Optional.empty();
        }

        String key = name.trim().toLowerCase();
        CachedNick cached = nicks.get(key);

        if (cached != null) {
            cached.touch();
            return Optional.of(cached.player);
        }

        return Optional.empty();
    }

    /** Best nick that differs from the target by at most one edit. */
    public Optional<PlayerContext> resolveFuzzy(String name) {

        if (name == null || name.length() < 4) {
            return Optional.empty();
        }

        String target = name.trim().toLowerCase();

        PlayerContext best = null;
        int bestDistance = Integer.MAX_VALUE;

        for (Map.Entry<String, CachedNick> entry :
                nicks.entrySet()) {

            String candidate = entry.getKey();

            if (Math.abs(candidate.length() - target.length()) > 1) {
                continue;
            }

            int distance = levenshtein(target, candidate);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = entry.getValue().player;
            }
        }

        if (best != null && bestDistance <= 1) {
            // Touch the matched entry
            for (CachedNick cn : nicks.values()) {
                if (cn.player.name().equalsIgnoreCase(best.name())) {
                    cn.touch();
                    break;
                }
            }
            return Optional.of(best);
        }

        return Optional.empty();
    }

    /** All nicks that appear inside the text (longest first). */
    public List<PlayerContext> findIn(String text) {

        List<PlayerContext> result = new ArrayList<>();

        if (text == null || text.isBlank()) {
            return result;
        }

        String lower = text.toLowerCase();

        for (CachedNick cached : nicks.values()) {

            String name = cached.player.name().toLowerCase();

            if (containsWord(lower, name)) {
                cached.touch();
                result.add(cached.player);
            }
        }

        result.sort(
                (a, b) -> b.name().length() - a.name().length()
        );

        return result;
    }

    /** Removes entries not accessed within the stale threshold. */
    public void cleanupStaleEntries() {
        long now = System.currentTimeMillis();
        long cutoff = now - STALE_THRESHOLD_MS;

        nicks.entrySet().removeIf(entry ->
                entry.getValue().lastAccessed < cutoff
        );

        lastCleanupAt = now;
    }

    /** Triggers cleanup if enough time has passed since last cleanup. */
    private void maybeCleanup() {
        long now = System.currentTimeMillis();
        if (now - lastCleanupAt > CLEANUP_INTERVAL_MS) {
            cleanupStaleEntries();
        }
    }

    /** Evicts the oldest entry (LRU). */
    private void evictOldest() {
        if (!nicks.isEmpty()) {
            String oldest = nicks.keySet().iterator().next();
            nicks.remove(oldest);
        }
    }

    private static boolean containsWord(String text, String name) {

        int index = text.indexOf(name);

        while (index >= 0) {

            int end = index + name.length();

            boolean left =
                    index == 0 ||
                            !TextNormalizer.isNameChar(
                                    text.charAt(index - 1)
                            );

            boolean right =
                    end >= text.length() ||
                            !TextNormalizer.isNameChar(
                                    text.charAt(end)
                            );

            if (left && right) {
                return true;
            }

            index = text.indexOf(name, index + 1);
        }

        return false;
    }

    private static int levenshtein(String a, String b) {

        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];

        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }

        for (int i = 1; i <= a.length(); i++) {

            current[0] = i;

            for (int j = 1; j <= b.length(); j++) {

                int cost = a.charAt(i - 1) == b.charAt(j - 1)
                        ? 0
                        : 1;

                current[j] = Math.min(
                        Math.min(
                                current[j - 1] + 1,
                                previous[j] + 1
                        ),
                        previous[j - 1] + cost
                );
            }

            int[] swap = previous;
            previous = current;
            current = swap;
        }

        return previous[b.length()];
    }

    /** Same offline-style UUID scheme as {@code ChatTextProcessor}. */
    private static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(
                ("OfflinePlayer:" + name)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)
        );
    }

    /** Common rank/role prefixes that are never real nicks. */
    static final java.util.Set<String> RANK_PREFIXES =
            java.util.Set.of(
                    "senior", "junior", "admin", "administrator",
                    "moderator", "mod", "helper", "vip", "premium",
                    "deluxe", "gold", "silver", "bronze", "diamond",
                    "emerald", "ruby", "staff", "owner", "founder",
                    "manager", "supervisor", "trainee", "trial",
                    "retired", "former", "head", "lead", "dev",
                    "developer", "builder", "tech", "support", "legend"
            );

    /**
     * True for plausible Minecraft nicks: 3–16 chars, letters/digits/
     * underscore only. A leading underscore is allowed (Minecraft
     * accounts such as {@code _Dima} are common); only NPC and
     * placeholder names that begin with other special chars (#, %, ...)
     * are rejected, plus common rank/role prefixes.
     */
    private static boolean isValidNick(String name) {

        if (name.length() < 3 || name.length() > 16) {
            return false;
        }

        char first = name.charAt(0);

        if (!Character.isLetterOrDigit(first) && first != '_') {
            return false;
        }

        for (int i = 1; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_') {
                return false;
            }
        }

        // reject rank/role prefixes (case-insensitive)
        if (RANK_PREFIXES.contains(name.toLowerCase())) {
            return false;
        }

        return true;
    }
}
