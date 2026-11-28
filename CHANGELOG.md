# Changelog

## v1.5.2-resync

### Fixes
- **Nick detection conflicts** — when all detection layers are enabled, `merge` now prefers the online (tab-list) player over an offline/alias guess at the same range, preventing punishing the wrong account (`Glebatty` ↔ `Mr67`).
- **Stale cache mappings** — `NickCache.remember(PlayerContext)` upgrades placeholder entries to the real online UUID; `loadFromDatabase` never downgrades an online entry.
- **Essentials nick tracker** — a nick now belongs to one account only; `learn` drops stale mappings and `observeMessage` removes the old nick on change.
- **Display-name matching** — `PlayerResolver.resolveByDisplayName` uses word-boundary instead of raw `contains`, so a display name that is a substring of a longer word no longer claims it.
- **Underscore nicks** — nicks starting with `_` (e.g. `_Dima`) are now stored in the DB (`isValidNick` allows a leading `_`).
- **`/stdb cleardb`** — full DB wipe now works (FTS5 `delete-all` instead of `rebuild`, which threw `corrupt vtab`); requires double confirmation (`/stdb cleardb 1`).
- **`/stdb search` / `hardsearch`** — added pagination (`[page]` arg + `[<< Page N/M >>]` nav) so large result sets no longer flood the chat.

## v1.5.1-resync

### New features
- **SQLite database** — nicks, punishments and audit log persist in `config/stafftools.db` (WAL mode). JSON history auto-migrates on first run.
- **`/stdb` command** — database management:
  - `list [page]` — paginated nick list (clickable, copies on click).
  - `search <text>` / `hardsearch <text>` — substring nick search.
  - `status` — file size, row counts.
  - `reload` — force reload nick cache from DB.
  - `delete <nick>` — remove a nick.
  - `export` — dump full DB to 3 CSV files.
- **Nick autocomplete** — nicks from DB (including offline players) are clickable in chat (opens actions popup) and marked ignored for audit/profiler to avoid spam.
- **Audit DB tab** — filter chip "База данных" shows DB log + stats (file size, counts) in a vertical split.
- **Custom icons** — rail icons generated as PNG textures.
- **Sounds** — distinct UI sounds per action/notification.
- **`<reason>` placeholder** — modal input with accidental-Enter guard, bordered field.
- **Guidebook** — in-game markdown-style help (bottom of rail), now includes `/stdb`.
- **JSON localization** — `assets/stafftools/lang/{ru,en}.json`.

### Improvements
- 12 redesigned themes with distinct surface/border/text tones per accent.
- Hover card polish: gradient header, accent stripe, pulsing status dot.
- Batched audit DB writes (every 5s).
- Nick validation rejects NPC/placeholder names (`#`, `%`, etc.).
- `stdb` output uses theme colors.

### Fixes
- Reason modal text field centered inside its border.
- `/stdb list` shows real DB count.
- Pagination single-line with clickable arrows only.
- `hardsearch` uses reliable `LIKE` contains-match.
- Ignored nicks still open the actions popup on click.

## v1.5.0-resync
- Initial resync baseline.