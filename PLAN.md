# Media app for Fire TV Stick 4K Max: development plan

Status as of 1 December 2026: plan approved; tools installed; **F0 complete**: tested on the stick with a remote simulated via ADB. **F1 complete** (except for folder selection by browsing, postponed to F2): 4K test passed for network, video, HDR10 and DTS audio; PC discovery on the network done (from NOVA). Instructions in [README.md](README.md).

## 0. Decisions made

- Device verified via ADB: model `AFTKA` (Fire TV Stick 4K Max, 1st generation), Fire OS 7.6.8.8, Android 9 (API 28), UI at 1920x1080 with density 320 (960x540 dp). 32-bit ABI only (`armeabi-v7a`): any native libraries, such as FFmpeg, must be built for this ABI.
- SMB: for now only **Windows** shares, SMB 2/3. NAS and SMB1 later.
- Player: Media3 ExoPlayer + smbj.
- All the proposals in section 4 (1-12) approved. The "Later" items remain postponed.
- Profiles: a single user for now; default choice: a `profileId` column in the progress, favorites and watched tables.

## 1. Requirements

**Home**
- Rotating backdrop with images of the content in the library, with logo.
- Top bar: burger menu on the left (Settings, Profile, others to be decided), HOME / MOVIES / TV SHOWS in the center.
- Carousels: Continue watching (with resume), Movies, TV Shows, Favorites.
  - In the original text the TV Shows carousel mentions "content of type MOVIE": interpreted as a typo (TV Shows).

**Movies and TV Shows (listing screens)**
- Grid of posters with the title underneath.
- A key switches to the list view: large poster on the left (follows the selected item), alphabetical list on the right.

**Movie details**
- Backdrop from the movie, title, description, cast at the bottom.
- Play, Favorites, Mark as watched. Burger menu at the top right (content to be defined).

**TV Shows**
- Episode selection first, divided by season; then the episode details, as for movies.

**Settings > Network**
- Discovery of devices on the local network, SMB access, default SMB folder.
- Automatic content update on every launch.

**Metadata**: Movies / TV Shows classification from the video resource's data, enrichment with TMDB.

**Style**: inspired by Apple TV (shapes, typography, focus animations).

## 2. Technical choices

| Area | Choice | Reason |
|---|---|---|
| Platform | Fire OS 7 (Android 9), `minSdk 28` | It is the system of the stick in use. Stays compatible with Fire OS 8. Codecs, Dolby Vision and passthrough are verified with the F1 test. |
| Language and UI | Kotlin, Jetpack Compose for TV | Remote-control focus handling designed in from the start. |
| Data | Room (library, progress, favorites, watched) | The library opens immediately from the cache. |
| Images | Coil | Disk cache; backdrops at most `w1280` (little RAM on the stick). |
| DI and jobs | Hilt, WorkManager, coroutines | Background scanning. |
| SMB credentials | Encryption with a key in Android Keystore, stored in DataStore | `EncryptedSharedPreferences` is deprecated. |
| SMB | smbj (SMB 2/3), with SMB signing | Windows 11 24H2 requires signing by default: to be tested on the real PC in F1. |
| Player | Media3 ExoPlayer + `DataSource` on smbj | Better integration with hardware decoding, Dolby Vision and passthrough; for DTS/TrueHD without passthrough the FFmpeg extension must be built (NDK). |
| Font | Inter (SIL OFL) | The San Francisco license is limited to Apple platforms. |
| Icons | Material Symbols Rounded or Phosphor | Same caution as for SF Symbols. No Apple logos or assets. |
| Glass effect | Pre-blurred, downscaled images | Native blur (`RenderEffect`) requires API 31. |
| Versions (F0) | AGP 9.5.3, Gradle 9.6.0, JDK 17, Kotlin 2.4.21, Compose BOM 2026.11.01, tv-material 1.1.0, compileSdk 37.1, build-tools 36.0.0 | Compatibility confirmed by compilation. Compose 1.13.0 requires compileSdk 37.1. |
| TMDB | `it-IT` with `en-US` fallback | Free personal key in `local.properties`, outside the source code (it can still be extracted from the APK). Attribution screen required. |

Recognition: file and folder names (title, year, `SxxEyy`) + the file's internal tags when present; the tags alone are often missing.

Windows PC discovery: scan of port 445 on the subnet as the main method, name via NetBIOS when available, manual entry of an IP or name always possible. mDNS `_smb._tcp` postponed to NAS/Mac support (Windows normally does not publish it: to be verified).

Access: username and password (a dedicated read-only local user is recommended). Guest access is allowed only when the user turns it on (opt-in, for NAS devices); the app never accepts a guest session the user did not ask for.

F1 test: record the sustained read speed; a high-bitrate 4K file can require 50-100 Mbps. smbj read buffer and prefetching to be sized on this measurement.

## 3. Phases

| Phase | Content | Depends on | Done when |
|---|---|---|---|
| F0 | Android Studio (JDK 17, SDK), ADB on the Fire TV, project, theme, Inter, card with focus, top bar | none | The empty app opens on the stick and can be navigated with the remote |
| F1 | Network: discovery, credentials, folder browsing, default folder. **Technical test**: a real 4K file played via SMB | F0 | A folder can be chosen and saved; the test file plays without stutter |
| F2 | Scanner, Movies/TV Shows recognition, database | F1 | A real folder produces the correct list of movies, seasons, episodes |
| F3 | TMDB: matching, posters, backdrops, logos, plot, cast, manual correction | F2 | Titles have complete pages; a wrong match can be corrected |
| F4 | Home, HOME/MOVIES/TV SHOWS tabs, menu, carousels, grid and list | F3 | The whole library is navigable |
| F5 | Movie details, seasons and episodes, favorites, watched | F3 | Every item has its working page |
| F6 | Full player: resume, audio tracks, subtitles, Continue watching | F1 (link to the data: F2) | Exiting and re-entering, the video restarts from the right point |
| F7 | Update on every launch, errors and NAS off, performance, polish | F4, F5, F6 | Full test on the stick |

```mermaid
flowchart LR
  F0[F0 Base and design system] --> F1[F1 SMB network and 4K test]
  F1 --> F2[F2 Scanner and database]
  F2 --> F3[F3 TMDB]
  F3 --> F4[F4 Home, grids, list]
  F3 --> F5[F5 Movie and TV show pages]
  F1 --> F6[F6 Player]
  F4 --> F7[F7 Sync, errors, polish]
  F5 --> F7
  F6 --> F7
```

## 4. Additional proposals (1-12 approved)

Needed for normal use:
1. Audio and subtitle selection (internal and external `.srt`).
2. Rules for Continue watching: an item enters after 2 minutes, beyond 90% it counts as "watched"; Resume / From the beginning choice; manual removal.
3. Manual correction of TMDB matches and an "Unrecognized" section.
4. Incremental background scan: the saved library appears immediately.
5. NAS off or unreachable: warning and Retry, without deleting library, progress or favorites.
6. "Refresh library" button and scan status.

Recommended:
7. Search (on-screen keyboard; voice to be verified on Fire TV).
8. Automatic next episode and "next episode" in Continue watching. (Done in the player: a "Next episode" card in the last 40 s and automatic switch, plus the Info/Episodes panel, see `docs/UI_DESIGN.md`, last section. Still to do: "next episode" as a tile in Continue watching.)
9. "Recently added" carousel.
10. Filters and sorting by genre, year, date added, rating.
11. Mark an entire season or series as watched.
12. Multiple source folders (e.g. Movies and TV Shows on different paths).

Later: multiple profiles, PIN and parental controls, trailers, sagas, backup of favorites and progress.

Performance: cold start of the debug build about 6 s on the stick; measure the release build in F7.

Licenses: in F7, in the credits screen in Settings, the OFL notice of the Inter font must be included together with the TMDB attribution ([text](docs/licenses/Inter-OFL.txt)).

### F1 notes

- User's PC `<pc-ip>`, share `<share>`, folder `<folder>` (confirmed with the login).
- Negotiation without credentials (from the Mac): SMB 3.1.1, maximum read 8 MB, signing enabled but not required.
- Stick network: 5 GHz Wi-Fi. Measurements of 1 December 2026 on a 4K MKV of 31 GB (average 35 Mbps), debug build.
- **Bottleneck resolved:** 85% of the time of smbj's network thread was spent in the AES-CMAC verification of signatures in pure Java. Now the CMAC (`AesCmac.kt`, RFC 4493) uses the platform's AES; signing remains active. Verified with the RFC vectors and by comparison with BouncyCastle, and on the stick against the real server.

| Read | Before | After |
|---|---|---|
| 1 MB × 1 | 5.2 MB/s | 12.9 MB/s |
| 1 MB × 3 (used by the player) | 7.6 MB/s | 30.0 MB/s |
| 4 MB × 2 | 5.8 MB/s | 28.3 MB/s |

- 4K HEVC Main10 HDR10 video: hardware decoder `OMX.MTK.VIDEO.DECODER.HEVC`, about 3 s to start, no interruptions, 8 dropped frames in over 4 minutes. Pause and seeks work (resume in under 1 s). HDR output on the TV and Dolby Vision not verified.
- AC3 audio (1080p movie): passthrough over HDMI (AC3 offload output).
- DTS audio: solved with Jellyfin's FFmpeg decoder (`org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1`) and Media3 moved from 1.11.1 to 1.9.0 (the extensions must have the same version). In the APK the 32-bit library (`libffmpegJNI.so`, 1.36 MB) contains the `dca`, `truehd`, `mlp`, `ac3`, `eac3`, `flac`, `alac`, `aac`, `mp3`, `opus`, `vorbis` decoders (verified on the binary). Tested on the stick with *Back to the Future* (Italian DTS 5.1): decoder `ffmpegLavc-dca`, 6 channels at 48 kHz, 0 audio interruptions in over 3 minutes, about 130% CPU out of 400%, 242 MB of memory. The actual sound (and the downmix: the system output is stereo) can only be confirmed by the user. TrueHD and DTS-HD MA: decoders present, not tested with a file; the English DTS-HD track is not chosen by default.
- With Media3 1.9.0 `Format.colorInfo` is null in the log, but the video layer reaches the TV with BT.2020 PQ color space (`dumpsys SurfaceFlinger`) and the TV reports HDR10: HDR is signaled. Visual confirmation by the user is still pending.
- Media3 1.9.0 is older than 1.11.1: to be brought back to the latest when Jellyfin publishes the decoder for that version, or by building FFmpeg ourselves (NDK, about 1.07 GB).
- Possible optimization: reuse of read blocks (memory management uses about 20-40% of one core).
- Measurement log: `adb logcat -s FilmPerf`.
- PC discovery: scan of port 445 on the private /24 network (`HostScanner.kt`, derived from NOVA) + name from reverse lookup. Tested on the stick: finds the PC in a few seconds. mDNS postponed to NAS/Mac support.
- Network robustness (1 December 2026): before connecting, a test of port 445 with a maximum wait of 6 s (previously smbj could hang for minutes with the PC off). If an already open session drops (for example because of Windows inactivity: session expired, connection closed), the request is repeated once with a new connection; a failed login is never repeated (account lockout). "Retry" in the folder browser restarts from a new connection. Test: `SmbRetryPolicyTest`.
- Row highlighting in Settings: fixed with `InitialFocus` (wait of one frame and 150 ms), verified on the stick on 1 December 2026 in the new menu and in the Network screen.
- To do: polish of the folder selection.

F6/F7, frame rate: adapt the display mode to the movie (for example with `preferredDisplayModeId`), to avoid judder with 24p content on a 60 Hz output. To be verified on the stick.

## Reuse from NOVA CINEMA

Reference code: the NOVA video player (`nova-video-player/aos-Video`, Apache 2.0 license). Analyzed read-only on 1 December 2026.

**How NOVA is built**
- The fork contains only the UI. Networking (`FileCoreLibrary`) and the engine wrapper (`MediaLib`) are official repositories at pinned commits.
- The video engine is AVOS (C, FFmpeg). The fork does not build it: it copies 80 `.so` libraries from the official 6.6.4 APK (`armeabi-v7a` version: 32.0 MB; universal: 93.1 MB).
- For SMB the engine does not read directly: it goes through a local HTTP proxy (`StreamOverHttp`).
- FFmpeg is built with `config_full.sh`: all decoders (hence DTS, TrueHD, MLP), no GPL options (hence LGPL). Deduced from the scripts; not verified on the libraries.
- The Java wrapper (`AvosMediaPlayer`, `LibAvos`, `IMediaPlayer`) does not depend on the rest of NOVA, but the Java package names must remain `com.archos.medialib` for the native bindings (to be verified).

**Taken**
- `HostScanner.kt` from `TcpDiscovery` (Apache 2.0; see `NOTICE`).
- Idea to reuse in F6: automatic selection of the screen refresh rate (`Player.java`, `preferredDisplayModeId` block: first the rate that is a multiple of the frame rate, then the one with the least judder, at equal resolution).

**Not taken, and why**
- `StreamOverHttp`: listens with `ServerSocket(0)` on all interfaces, without a token. While a movie is playing, another device on the network could read it.
- NOVA's password storage (`NetworkCredentialsDatabase`): reversible encryption. We keep Android Keystore.
- NOVA's modified `smbj` (`v0.15.0-nova2`): two changes to cache and letter case, none on signing. We keep `AesCmac`.
- NOVA's Leanback UI and protocols other than SMB (jcifs-ng, jupnp, sshj, sardine): out of scope for now.

**Choice for DTS/TrueHD: made on 1 December 2026.** Option A (a single player, ExoPlayer + Jellyfin decoder). Option C (NOVA's AVOS as a fallback player) remains available if a file would not work any other way. The user wants to use NOVA as a base to improve, not as a simple fork: the next parts to evaluate are those of the library (title recognition and TMDb scraper of `MediaLib`), then other UI ideas.

## 5. Still open

- "With logo" on the home: title logo shown (from TMDB) or app logo? Needed in F4.
- Final app name (provisional: "Film"; now **Kinora**, see the last section).

## Notes: Network screen (1 December 2026)

Redone on the model of NOVA Cinema (organization only, no code copied): burger menu with Network and Settings; overview with **Saved folder** (Open, Test connection, Remove with confirmation), **Computers found** (automatic search on opening) and **Add manually** (login form). Tested on the stick: initial focus highlighted (also verifies `InitialFocus`), connection test "61 items", folder opened in 618 ms. NOVA's "Scan" is not there: it will arrive with F2 (library).
Not tested: Remove all the way through (it would delete the password) and saving a different folder from the form.

## TMDb key (decision of 1 December 2026)

For development only, a TMDb key is read from `local.properties` (`tmdb.apiKey`, excluded from git) and enters `BuildConfig.TMDB_API_KEY` only in the **debug** and **profile** builds; the **release** build has an empty string. The distributed app contains no key: users enter their own in Settings → TMDb (implemented). Never write the key in versioned files, logs or messages.

## F2 notes: library (1 December 2026)

Designed by Opus (`docs/LIBRARY_PLAN.md`), written by Sonnet agents in seven tasks, wired up and tested on the stick.

**Choices that change the table of approved proposals:** **JSON** store (`filesDir/library/library.json`) instead of Room (Room requires KSP, not verified with Kotlin 2.4.21/AGP 9; we can switch to Room behind `LibraryStore` in F5/F6); no Hilt or WorkManager; Coil 3 + OkHttp 5; TMDb already in F2.

**Measurements on the stick (debug build, 5 GHz Wi-Fi, real folder):**
- First scan: SMB walk 6.9 s (97 folders, 668 files), classification 2.3 s, TMDb matching 8.2 s, total 17.8 s.
- Second launch: the saved library appears immediately; the scan takes about 9 s and finds only 1 item to match (the already known duplicate), 56 ms, with no TMDb requests.
- Result on real data: 41 movies and 22 TV shows (63 items); 58 matched with confidence, 4 "to verify", 1 not found.
- Memory: 152 MB PSS in total; image cache 1.7 MB; library file 472 KB. The TMDb key appears neither in the logs nor in the library file.
- 255 unit tests green (2 skipped, already present).

**To verify / known limits:**
- To verify: "The secret woman" (a 2026 movie not known to TMDb under that title, matched to a wrong movie with low confidence); "Doctor Who Special" (a folder of specials, not a TMDb series: NOT_FOUND); the three Godfather films are correct but marked "to verify" because the title contains Italian and English together.
- For TV shows already matched, metadata for new episodes or seasons that arrived later is not downloaded (to do in F3).
- Manual match correction and the "Unrecognized" section are in F3 (the candidates are already saved).
- Not tested on the stick: TMDb unreachable, build without key, PC off, scan during playback.
- `DebugListing.dump(server)` (debug only) collects the real tree with the `FilmScan` tag, but floods the log buffer: wired up by hand only.
- On Fire OS debug-level logs (`Log.d`) do not appear: use `Log.i`.

## F4+F5 notes: new screens (2 December 2026)

Redesign modeled on the user's photos (Cinaura and NOVA), Opus plan in `docs/METADATA_PLAN.md`, wiring notes in `docs/METADATA_NOTES_WAVE1.md`, written by Sonnet agents in 10 tasks. **§5 "with logo" closed: title logo from TMDb.** Decisions confirmed by the user: grid without titles under the posters; position saving already now. User state (favorites, watched, progress) in `filesDir/user/state-default.json`, separate from the library.

**Tested on the stick:**
- Home with full-screen backdrop, logo, data row, Continue watching / Movies / TV Shows rows with title and year; MOVIES grid with 7 columns with counter and title of the selected item; list view with large poster, years or "3 movies" and A–Z index; MENU key switches view; collections (Back to the Future, The Godfather) with a sub-grid by year; movie pages (logo, rating, score, runtime, genres, plot, technical and language badges, Play/favorite/watched, round cast) and TV show pages (logo, TV-14, season tabs, episodes with images and Italian titles).
- Metadata update: 63 titles in 6.6 s (40/41 movies and 20/21 TV shows with logo, 39 movies with rating, 5 TMDb collections).
- Favorite saved; Back returns to the same item and view; after 2 min 44 s of an episode the bar and Continue watching appear; resume restarts from the saved point.
- **Profile** build (R8, not debug): launch 1.1 s (debug 6.6 s), library update 5.4 s, SMB and FFmpeg DTS decoder working, 128 MB PSS, TMDb key absent from the logs. Smoothness in the grid: 50th percentile 19 ms, 90th 24 ms (target < 25 ms reached); the "82% slow frames" from gfxinfo is due to keys injected by ADB (input latency).
- 419 unit tests green.

**Problems found (to be fixed):**
1. The first Home backdrop stays without a logo after the metadata update, until the focus moves (the displayed item is not refreshed). **Fixed on 3 December, to be verified on the stick:** on entry the focus is on the first card and the hero follows that item, saved before the update; now the updated version is found again by key (`HomeScreen`, `heroItem`).
2. Counter "35 movies and 2 collections": counts only single movies; T7 foresaw including the movies in the collections ("41 movies and 2 collections"). **Fixed on 3 December:** the Home used its own duplicate counter (`HomeLogic.counts`, removed); now it uses `catalogCountLabel` like the grid.
3. 4K DTS playback (Back to the Future) with the profile build: 2 buffering pauses in the first 15 s (none in F1) — to investigate (scan/images in parallel, Wi-Fi on wake-up). From the 2 December logs: start with about 3 s of buffer, then the buffer empties (173 ms and 307 ms) and restarts with about 2 s; loading did not keep up with the 35 Mbps in the first seconds. On 3 December measurement logs were added (tag FilmPerf: `play start`, `state` with time and position, `smb open/close` with duration, `smb chunk wait` for waits over 400 ms) to compare: speed test, start from Browse vs from the page, with and without a library update in progress, from the start vs resume.

**Player defects reported by the user on 3 December (fixed, to be tested on the stick):**
4. Audio and subtitle language not remembered on resume. Now the choice made in the player is saved in the user state (`UserState.tracks`, key = movie or series, so it applies to all episodes) and reapplied to the first known tracks: same language required, then the most similar by forced flag, label, channels and format (`TrackMatcher`, `TrackMemory`). Only what the user changes is saved, and only for the type touched (changing the audio does not record the subtitles), so an episode without that language does not erase the choice. "None" for subtitles is restored as Media3 does it (forced subtitles remain). The choice is derived from the parameters as soon as they change (Opus review: if the selection stays the same, e.g. "None" with subtitles already off, the tracks do not change and no event would arrive). Fast forward/rewind held down: one jump every 8 repeats. Logs `tracks restored` / `tracks chosen` and, for testing only, `media key <code>`. From the network folder (Browse) nothing is saved.
5. Play/pause did not respond with the controls hidden. Now `MainActivity.dispatchKeyEvent` passes play/pause, play, pause, fast forward and rewind to the open player (`PlayerKeyRouter`) before the focus; on pause and after a seek the controls appear.
6. Back with the controls visible closed the video. Now it hides them (`BackHandler` active only with controls visible); with the controls hidden it closes the video as before.

**Tests on the stick of 3 December (profile build):**
- Counter: "41 movies and 2 collections" ✓. Hero logo: the Home shows the logos; the case of the defect (logos arriving during the update) is not reproducible with the profile build (`library.json` cannot be deleted without `run-as`): to be verified with the debug build.
- Play/pause with controls hidden ✓ (key 85 reaches the app), fast forward +30 s ✓ with controls visible, Back with controls visible hides them ✓, Back with controls hidden closes the video ✓.
- Tracks: Italian subtitles and then English audio chosen and saved (`tracks chosen`), reapplied on resume (`tracks restored`) without spurious recordings ✓; changing only the audio leaves the subtitles ✓; "None" saved as `textOff` ✓ (an Italian forced track remains selected without visible text). Not tested: inheritance on the next episode of a series.
- Buffering, Back to the Future (35 Mbps): from the start ready in 2.7 s with 4.5 s of reserve, 0 pauses in 40 s. Resume mid-file: ready with about 1 s of reserve (Media3 1.9 default: 1000 ms, after a pause 2000 ms; ExoPlayer 2 used 2500/5000); 1 pause in 2 resumes. At start the file is reopened 3-4 times (start, index at the end of the file, data, and again after the tracks are restored) and every `close()` of `SmbDataSource` can block for up to 0.7 s waiting for the reads in progress. Fix being planned with Opus.
- UI note: in the page the ↺ button restarts from the beginning; "Remove progress" is in the "…" panel.

**4K graphics, tab bar, 16:9 tiles, new player (3 December, to be tested on the stick):** plan and style by Opus in `docs/UI_DESIGN.md`, written by Sonnet agents in 3 waves, Opus review (approved; 2 medium and 5 minor problems fixed). 533 tests green, debug and profile builds. Key points: the UI stays at 1920x1080 (Fire OS limit), only the video is 4K; images requested at the exact size (logos and stills from `original`, large poster w780); tab bar in a dark pill with the chosen tab light; third view "Tiles" (16:9 only with a backdrop without text + logo from TMDb, the others in "Other titles" as posters); `MetaSchema` 3 → on first launch a details update of all titles (no search); player with Compose controls above the SurfaceView (logo, title, thin bar, times, Speed/Subtitles/Audio/Fit buttons with translucent menus), accumulated seeks with a single `seekTo` on release. Checklist for the stick in `docs/UI_DESIGN.md` section (E); questions for the user in (F).

**16:9 tiles in the Home too (3 December, to be tested on the stick):** request from the user after the test (tiles style approved in the Movies screen). Opus plan at the end of `docs/UI_DESIGN.md`: "Movies"/"TV Shows"/"Favorites" rows with only the eligible titles (backdrop without text + logo) as `WideArtCard` 198×111, the rest in "Other movies"/"Other shows"/"Other favorites" as posters; `HomeLogic.WIDE_ROWS` to go back. Opus review: blocked for the focus lost when a title changes row during matching → fixed with `HomeLogic.relocate` (same card, twin row, first card), focus recovery and a check that the user has not gone elsewhere; re-approved. 548 tests green.

**Not tested:** side menu (Refresh library, Network, Settings), "…" and episode panels, mark watched beyond 90%, "Remove folder" (favorites kept), resume of a 4K file, forced close during playback (flush).

## Tests on the stick of 8 December 2026

**Infinite hang while loading (found, fixed, to be verified on the stick).**
- Symptom: play with no start and no error, for 6-15 minutes. The process had been alive for 4.8 days; the connection to the PC had died midway (sent data never acknowledged) and smbj still considered it good. `openFile` unblocked only when the system closed the socket (`smb open ms=935784`).
- Fix (Opus plan and review): own sockets for smbj with `TCP_USER_TIMEOUT` 15 s; socket closed before `close()`; the scan discards a connection that does not respond (only if it is the one in use and with no open files); new connection after 2 minutes of inactivity with no open files; a cancelled request does not rebuild the connection; logs `smb connect/reconnect/retry/abort`, `load error`.
- Not covered: if `smb socket user_timeout=false` on some device, a timed check is needed.

**Multiple copies of the app (fixed, to be verified).** Three `MainActivity` instances stacked (the first started with `am start -n`), one hidden one had been holding a paused player with the HEVC decoder since 3 December. Now `launchMode="singleTask"` and the player calls `stop()` in the background and `prepare()` on return (it stays paused).

**Stick network speed (solved by rebooting).** After 7 days powered on, the stick was receiving about 8-9 Mbps (the app's speed test and a file sent from the Mac; sending at 45 Mbps, Mac from the PC at 51 Mbps). After a reboot: speed test 123 / 222 / 215 Mbps, like on 1 December. If 4K starts pausing again, first the speed test and a reboot.

**Verified.** "41 movies and 2 collections"; tiles grid with frames p50 10 ms, p90 14 ms; memory 122 MB on the Home, 140 MB after the grid, 166 MB in 4K; video 3840×2076 on the hardware plane; focus restored on the collection and Back toward the bar.

**To watch.** The logo of "After the Hunt" is hard to read on the tile; with the focus on the bar the header still shows the last title; at every scan 1 "new" item shows up that is then merged (22 final TV shows versus 23).

### After the reboot, with the fixed build

**Passed.**
- 4K buffering (Back to the Future, 35 Mbps): from the start ready in 2.3 s (3.8 s of reserve), 0 pauses in 75 s; resume with saved tracks ready in 1.5 s, 0 pauses; forward/backward ready in 0.9-1.4 s; six presses in a row = a single `seek commit` and a single `smb open`.
- Connection: `smb socket user_timeout=true`, reconnection after inactivity (`smb reconnect idle_s=169`, video in 0.8 s), a single copy of the app with three ways of reopening.
- Fire TV Home and return: decoder released, 94 MB in the background; on return paused, same point, controls visible, ready in 1.6 s.
- Player: Speed/Subtitles/Audio/Fit menus, Back hides the controls and then closes, 1.25× with DTS, episode row with title and logo. TMDb key: 0 occurrences in the logs.
- "Nord Sud Ovest Est": title in text because the only logo on TMDb (Italian) is 1020×1032 and `LogoPicker` discards logos taller than wide (minimum aspect ratio 1.0). It is not the hero defect. Admitting nearly square logos: decided on 11 December, yes (see the end).

**Found and fixed (Opus review, verified on the stick).** "Speed not available" warning never shown with E-AC3 when choosing while paused; image-based subtitles (PGS) above the bar (now the view moves up by 18%: a cue at the top can leave the frame while the controls are visible). Temporary `media key` log removed. 553 tests (2 skipped).

**Missed targets (open).** Home rows p50 19 ms / p90 32 ms (tiles-in-the-Home criterion: < 25 ms, so not met); player controls p90 27 ms; 4K at full buffer 279 MB (1 December: 242 MB). Memory right after app launch within limits (122 MB Home, 140 MB after the grid); 187 MB on the Home after a long session. Remedy already written in UI_DESIGN (E)7: images at w500/w300.

**Not verified.** The dead-connection hang is fixed but not reproduced again: try suspending the PC for a few minutes and then play (it must start in a few seconds), and play with the PC off (error within about half a minute, never an infinite load). Seek while holding the key (only the burst was tested); Home focus during matching; sound and HDR on the TV.

### 11 December 2026: uniform tiles, faint pill, nearly square logos

At the user's request: Tiles view and Home with a single list of 16:9 tiles (poster cropped at the top if backdrop and logo are missing, title only if that is missing too; no more "Other titles / Other movies"); faint pill for the selected item (`SelectedFaint`) on all screens; `LogoPicker` admits logos with aspect ratio >= 0.90 and `MetaSchema.CURRENT` moves to 4 (a single pass over the TMDb details on first launch). Details in `docs/UI_DESIGN.md` (last section). To be tested on the stick: poster cropping, pill on the bar without flashes, logo of "Nord Sud Ovest Est".

## 11 Dec 2026 — test on the stick of the graphics and player changes (partial)

- Tested (profile APK, library in cache): Home with one row for Movies/TV Shows/Favorites, single 16:9 Tiles grid with cropped posters and collections with the badge, faint pill (bar, season tabs, Home).
- Scrim on the cropped posters darkened (`POSTER_SCRIM`) after the test: The Godfather (light poster) was hard to read. The overlap with the title printed on the poster remains (Shakespeare's Mother, Back to the Future).
- Second test (PC reachable), Dexter S6: the Info tab (plot, Video 1080p, Audio, Subtitles) and the Episodes tab (seasons, tiles, "Now playing", "Watched") open; Down from the bar opens Info and the controls block moves up. Episode change from the Episodes tab: in the logs `player release` before `play start`, then `tracks restored` with the same audio and subtitles. Next episode: `nextup armed left=40s` and "In N s" card, at end of file `progress finished S6E8` + `next episode auto S6E8->S6E9` (S6E8 no longer appears in "Continue watching"); the new episode starts with the Italian subtitles.
- Nearly square logos: schema 4 pass executed. "Nord Sud Ovest Est" remains a cropped poster because TMDb only has backdrops with lettering (language `it`, none without text): the "backdrop without text + logo" rule is not satisfied, the 1020×1032 logo would now be accepted.
- NOT tested: Back on the page (unit tests only), last episode/movie at end of file, switching from HDR to HDR, hold-to-seek with the real remote, dropped frames and memory with the panel open in 4K, flash of the pill in the bar.

## 11 Dec 2026 — name and icon

Name **Kinora** (repository `kinora-tv`), banner and icon in the style of the app (`docs/icon/`). APK installed on the stick: banner visible in the launcher next to the other apps. Trademark search done on 12 Dec 2026 (EUIPO, UIBM): no "Kinora" mark in the software classes 9, 41 or 42 (EUIPO); one Italian "Kinora" registration of 2019 whose classes are not shown by the database; WIPO not checked. Several small hobby projects on GitHub use the same name.
