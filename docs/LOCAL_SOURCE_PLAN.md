# Local storage source — plan (approved by the owner on 22 Dec 2026, with mockups loc-01 to loc-09 and the recommended decisions)

Planned by Opus against commit 8239536. `[DEVICE]` marks what only a real device can confirm.

## Design

- **Source registry** (`filesDir/sources/sources.json`, atomic writes, `.bad` quarantine) replaces the single SMB folder.
  Each profile stores only a source id (`source_prefs`, `ProfileKeys.key("source", id)`; covered by profile deletion and sweep).
  No saved choice means `defaultId`.
- New package `source/`: `LibrarySource` (`SmbSource` keeps the existing `sourceIdOf` byte for byte; `LocalSource(volumeId,
  volumeLabel, folder)` with id `"l-" + 16 hex of SHA-256("local|volumeId|folder")`, path relative to the volume),
  `ScanAccess` (lister, availability, problem; no Media3), `PlayableMedia` (key, uri, data source factory, chapters),
  `SourceBackends`. A new file-based source needs only a new backend.
- **One library file and metadata cache per source** (`library/sources/<id>/`). The migrated SMB library stays where it is.
- `LibraryRepository.activate(source)` replaces `start()`: epoch bump, cancel, load that source's file, publish, then refresh if
  older than 15 minutes, else rematch. Every run captures its own source and store. `play()` checks `lib.sourceId`.
- `ScanStatus.Offline` gains `SERVER | DRIVE_MISSING | PERMISSION | OTHER`.

## Migration

If `sources.json` is missing: read the `smb` DataStore and write one entry (same id, `legacyStore`, `defaultId`) in a single
atomic write. Copy the encrypted password as is. A read failure writes nothing. Leave the DataStore in place until the source
is removed. History, favourites and metadata files are not moved.

## Storage access (minSdk 28, targetSdk 36)

| Android | Mechanism |
|---|---|
| 9 (Fire OS 7) | `READ_EXTERNAL_STORAGE`, direct paths |
| 10 | Same, plus `requestLegacyExternalStorage` |
| 11+ | `MANAGE_EXTERNAL_STORAGE`, `isExternalStorageManager()` |
| 11+ fallback | `READ_EXTERNAL_STORAGE` (11–12) or `READ_MEDIA_VIDEO` (13+): indexed videos only |

No write permission. Some TVs lack the all-files settings page: catch and fall back (per-app page, general page, media
permission, app details). Ask only when Local library is opened, after our explanation screen. States:
`FULL | LIMITED | ASK | BLOCKED`, re-checked on resume.

Volumes: `StorageManager.storageVolumes` (mounted only); path from `directory` (API 30+) or `/storage/<uuid>`, only if
readable. No UUID means browse and play only. Hide names starting with `.` or `$`, and `Android`, `LOST.DIR` at the root.
Receiver for mount and eject events.

**A missing drive must never look like an empty folder:** a null listing throws; mount and access are checked before and after
the walk; a FULL library is not rescanned with LIMITED access.

`[DEVICE]`: whether the Fire TV stick shows a USB drive to apps at all, which file systems mount (FAT32 caps files at 4 GB),
permission screens with the remote, 4K read speed, behaviour on unplug and standby.

## Behaviour

- Switching profile shows that source's saved library at once. Guest starts on the last profile's source; changes last for the
  session. An unavailable source never falls back to another one. Removing a source deletes its library, caches and password,
  never user state.
- Explorer (Settings > Library > Local library): volumes, then folders and videos in natural order; top button "Use as library
  folder". `LocalNav` is separate from the SMB `ExplorerNav`; shared visuals move to `ui/explorer/`.
- Playing a file in the active library behaves as today. Outside it, progress goes in a new defaulted field
  `UserState.files` (key `f:<volumeId>:<path>`, 200 most recent, no new `UserMediaType`, no version bump), not shown on Home.
  Resume or start over is asked. Next episode only when `EpisodePatterns` clearly matches. External subtitle files stay out of
  scope.
- On eject: save position, release the player at once, cancel a scan of that volume.

## Mockups (`docs/reference/mockups/loc-*`)

Settings (Library under "This profile"), Library (normal, no source, drive missing), Source list, Source details, Remove
confirmation, permission (explanation, blocked, limited notice), volumes, folder, empty/error, resume dialog, change-source
confirmation, Home with drive missing and with no source, drive removed during playback, Network tiles. Check German lengths.

## Phases

Sonnet writes, Opus reviews; one agent at a time on `FilmApp.kt`; new strings in all 5 languages;
`testDebugUnitTest lintDebug assembleDebug`; never log paths, hosts or credentials.

0. Mockups, decisions, USB check on the stick.
1. Source abstraction, SMB only, no visible change (tests pin `sourceIdOf`).
2. Player takes `PlayableMedia`, SMB only.
3. Per-source stores and `activate()` (A→B→A, switch mid-scan, choose during scan).
4. a) registry, migration, profile preference; b) source screens. Can ship alone; test upgrade over 0.9.0 with real data.
   The registry's `legacyStore` is taken from `library/legacy-owner` (written since phase 3), not from the `smb`
   DataStore, which may point to another folder. `library/sources/<id>/` folders with no registry entry are swept.
5. Local storage layer (manifest, `data/local/`, access table and walk-safety tests).
6. Explorer and permission screens.
7. Files outside the library (old state file still loads; old model reads the new one).
8. Unplug and reconnect.
9. README, full device checklist, one pass on an Android 11+ TV emulator or device.

## Owner decisions (recommended)

1. Move Library to "This profile": yes.
2. New profile's source: the one in use when created.
3. Guest: last profile's source, session only.
4. Files outside the library: remember position, not on Home.
5. File with a saved position: ask resume or start over.
6. Next episode outside the library: only when names clearly match.
7. Other sources' titles in Continue watching: hidden, not deleted.
8. Removing a source used by other profiles: allowed, with a warning.
9. "All files" access on Android 11+: yes.
10. If the stick cannot see USB drives, continue with phases 5–8: decide after the check.
