<p align="center">
  <img src="docs/icon/banner.png" alt="Kinora" width="640">
</p>

<h1 align="center">Kinora</h1>

<p align="center">
  A modern, Apple&nbsp;TV&#8209;style media player for <b>Fire&nbsp;TV</b> and <b>Android&nbsp;TV</b><br>
  that plays the movies and TV shows stored on your own computer or NAS (SMB&nbsp;share), on your Plex or Jellyfin
  server or on the device itself.
</p>

<p align="center">
  <img alt="version" src="https://img.shields.io/badge/version-0.16.0--beta-yellow">
  <img alt="platform" src="https://img.shields.io/badge/platform-Fire%20OS%207%20%2F%20Android%20TV-blue">
  <img alt="license" src="https://img.shields.io/badge/license-GPL--3.0-green">
</p>

> **Status: beta (`v0.16.0-beta`).** Kinora already plays and organises a real library every day,
> but it is an early release: several screens are unfinished and some rough edges remain.
> See [Current limitations](#current-limitations) and the [Roadmap](#roadmap).

<p align="center">
  <img src="docs/screenshots/profiles.jpg" alt="Who's watching? profile picker" width="48%">
  <img src="docs/screenshots/home.jpg" alt="Home" width="48%">
</p>
<p align="center">
  <img src="docs/screenshots/movies-grid.jpg" alt="Movies, poster grid" width="48%">
  <img src="docs/screenshots/show-detail.jpg" alt="TV show page" width="48%">
</p>
<p align="center">
  <img src="docs/screenshots/skip-recap.jpg" alt="Player with the Skip recap button" width="48%">
  <img src="docs/screenshots/skip-intro.jpg" alt="Player with the Skip intro button" width="48%">
</p>
<p align="center">
  <img src="docs/screenshots/player-episodes.jpg" alt="Player, Episodes tab" width="48%">
  <img src="docs/screenshots/player-info.jpg" alt="Player, Info tab" width="48%">
</p>

<sub>Screenshots were taken on a Fire TV Stick 4K Max running `v0.10.0-beta` in English. Posters, backdrops,
logos and video frames belong to their respective owners; artwork and metadata come from
[TMDB](https://www.themoviedb.org/).</sub>

## Features

**Your library, beautifully presented**
- Plays video files from an **SMB2/SMB3 share** (Windows PC, NAS, Samba). Nothing is uploaded anywhere:
  your files are streamed directly from your own machine.
- **Automatic computer discovery** on the local network (port 445 scan and mDNS announcements), showing each
  computer by its own name, or manual entry of an address or name.
  After signing in you **pick the folder in a built-in explorer** (shares, then folders): no paths to type.
  **Guest access** is available for NAS devices that allow it. Credentials are stored encrypted with the
  Android Keystore.
- **Local library**: a built-in explorer for the **internal storage and USB drives**. Play any video file, or use a
  folder as the library. Files are only read, never changed or deleted. If the drive is unplugged the saved library
  stays, and it is scanned again when the drive comes back.
- **Plex server** on your home network: see [Plex support](#plex-support).
- **Jellyfin server** on your home network: see [Jellyfin support](#jellyfin-support).
- **Saved sources**: network folders, local folders, Plex and Jellyfin servers are remembered, and each profile uses
  the one it chose. A Plex or Jellyfin server is never assigned to a profile automatically.
- **Automatic library scan**: movies and TV shows are recognised from folder and file names
  (title, year, `SxxEyy`), including multi-episode files, specials and movie collections.
- **Metadata and artwork from TMDB**: posters, backdrops, title logos, overviews, genres, content
  ratings, episode stills. You bring your own free TMDB API key (see [Getting started](#getting-started)).
- **Fix a wrong match**: from **⋯ Options** on a movie or show page, search TMDb by title,
  year or id and pick the right result, download the metadata again, or go back to the automatic match. The choice
  applies to every profile, survives rescans and is kept by Kinora only: your files and your Plex or Jellyfin
  server are not changed. Guests cannot fix a title.
- **Resume points from Plex** (new in `v0.16.0-beta`): what you started in another Plex app shows up in
  *Continue watching* and plays from where you left it; the newer of the server's position and Kinora's wins.
- **Hide a title**: from **⋯ Options**, hide a movie or a series for the active profile.
  It leaves Home, the grids, collections and *Continue watching*; files and history stay, and
  **Settings → Library → Hidden titles** shows it again. Guests cannot hide titles.
- **Home screen** with a large hero (title logo and backdrop) and rows for *Continue watching* (which also suggests the next episode of the series you are watching),
  *Movies*, *TV Shows* and *Favorites*.
- **Movies and TV Shows** in three views: list, poster grid and 16:9 *tiles*; A–Z index, collections,
  season tabs and episode cards.
- **Watched state, resume points and favorites**, with "mark as watched/unwatched" for single
  episodes or whole seasons.
- Library data is cached on the device, so the app opens instantly even when the PC is asleep.

**Profiles for the whole household**
- Up to **8 profiles**, each with a name and an avatar, chosen at launch and switched from the round avatar on
  the Home screen. The data saved before profiles goes to the first one you create.
- Each profile keeps its own watched state, resume points, favorites, interface and metadata language, subtitle
  style, view choices, hidden titles and library source. The saved sources and the TMDB key are shared. A guest cannot add a Plex
  or Jellyfin server.
- **Continue as Guest** and nothing is saved, except the sources you add. There is no PIN: profiles separate preferences, they do not protect them.

**A player built for the living room**
- Media3 / ExoPlayer with **4K HEVC and HDR10**, tested on a Fire TV Stick 4K Max.
- **Dolby Digital / Digital Plus pass-through** and a software FFmpeg decoder for **DTS** and other
  formats the hardware cannot decode.
- Apple&nbsp;TV&#8209;style controls: thin progress bar, accumulated seeking, playback speed,
  audio and subtitle menus (including **PGS** subtitles), video zoom (Fit / Fill / Zoom).
- **Info and Episodes tabs** inside the player: plot, technical details of the stream, and a season/episode
  browser to jump to any episode without leaving the player.
- **Next episode**: a card appears when the end credits start (from the Jellyfin server, TheIntroDB or an ending chapter of the file,
  otherwise near the end) and the next episode starts after the chosen delay (Back cancels it). With a scene after
  the credits, or when the end of the credits is uncertain, it waits for the end of the file.
- **Skip intro / Skip recap**: a pill appears at the bottom right when an intro or recap starts, taken from named
  chapters in MKV files, from the media segments of a Jellyfin server and from the community database [TheIntroDB](https://theintrodb.org) (which can be
  switched off in Settings > Library > External databases > TheIntroDB). OK skips it, Back dismisses it.
  Not offered on videos played from Plex.
- **Preferences per profile**: audio language (including the title's original one), subtitle mode and language,
  automatic next episode and its delay, and skip step (Settings > *Audio and subtitles* and *Playback*).
  Choices made in the player are **remembered per title** and take priority.
- **Library** screen in Settings with the last update and a manual refresh.
- **Subtitle style** in Settings > Audio and subtitles: style presets (Default, Large text, Classic, Outline) and size, text colour, background and edge, with a live preview. The subtitle **delay** is set during playback (±10 s) and remembered per movie and per series.
- **About and updates** *(new in `v0.12.0-beta`)*: an *About Kinora* screen with the
  version, credits, the full licence texts (readable offline) and a privacy summary, and a check for a newer
  version. It runs at most once a day (it can be switched off) or when you ask. Kinora never downloads or installs
  anything: it shows the version and, with a QR code, where to get it.
- Short logo animation at launch (about 4 s, not skippable), can be turned off in Settings.
- Resilient SMB streaming: tuned read-ahead for high-bitrate files, recovery from dropped connections,
  and the decoder is released when the app goes to the background.

## Plex support

> New in `v0.11.0-beta`.

Kinora can use a [Plex Media Server](https://www.plex.tv/) on your home network as a library source.

**What it does**
- **Sign-in with a code**: Kinora shows a code that you enter at `plex.tv/link` from a phone or computer. Your Plex
  password is never typed on the TV. The sign-in token is stored encrypted with the Android Keystore.
- **One server per source**, over HTTPS. You choose which movie and TV show libraries are included.
- **Direct play**: files are played as they are, without conversion.
- **Progress and watched state**: while you watch, the server receives the title and your position, and marking a
  title as watched or unwatched is passed on. Resume points saved on the server are shown, also in *Continue
  watching*, including those left by others using the same account. Reporting and reading are on for the profile that
  signed in and off for the others; change it in the source details with *Report to Plex what I watch*. A guest never
  reports.
- Posters, titles and plots come from TMDB, as for the other sources, so you still need your TMDB key.
- Favorites, watched state and resume points are kept in Kinora, per profile. The resume points of the server are
  read, not saved.

**To set it up:** **Menu → Settings → Library → Source → Add Plex**, then enter the code, pick the server and the
libraries. To remove the device from your account, use the list of authorized devices on the Plex website.

**Limits**
- Home network only: no remote access and no relay. The sign-in needs an internet connection.
- No transcoding: a file the device cannot play will not play.
- Watched marks made in other Plex apps are not imported; resume points are read.
- No *Skip intro* / *Skip recap* on Plex videos. The next-episode card still works.
- Tried on a Fire TV Stick 4K Max with one Linux server and a small library. Android TV and other servers are
  untested.

Kinora is an independent project: it is not affiliated with or endorsed by Plex, and does not use its logo. Use it
with your own media and according to the Plex terms of service.

## Jellyfin support

> New in `v0.13.0-beta`.

Kinora can use a [Jellyfin](https://jellyfin.org) server on your home network as a library source.
**Jellyfin 12 or newer is required.**

**What it does**
- **Finds the server** on your network, or you type its address.
- **Sign-in with Quick Connect**: Kinora shows a code that you approve from a device already signed in to your server.
  No password is typed on the TV. The access token is stored encrypted with the Android Keystore.
- **One server and one user per source.** You choose which movie and TV show libraries are included.
- **Direct play**: files are played as they are, without conversion.
- **Progress and watched state**: while you watch, the server receives the title and your position, and marking a
  title as watched or unwatched is passed on. Resume points saved on the server are shown, also in *Continue
  watching*. Reporting is on for the profile that signed in and off for the others; change it in the source details
  with *Report to Jellyfin what I watch*. A guest never reports.
- **Skip intro / recap and end credits** use the media segments of the server, when it has them.
- Posters, titles and plots come from TMDB, as for the other sources, so you still need your TMDB key.

**To set it up:** **Menu → Settings → Library → Source → Add Jellyfin**, pick the server, approve the code and choose
the libraries. Use a Jellyfin user that is not an administrator.

**Limits**
- Home network only: no remote access.
- A server without a certificate is reached over **plain HTTP, which is not encrypted**: anyone on the same network
  can read the access token and the video, or pose as the server. Kinora accepts HTTP only towards home network
  addresses and warns you. A server added over HTTPS, or one whose certificate was refused, is never moved to HTTP by itself. Self-signed certificates are not accepted.
- No password sign-in: Quick Connect must be enabled on the server.
- No transcoding: a file the device cannot play will not play.
- Watched marks made in other Jellyfin apps are not imported; resume points are read.
- Tried on a Fire TV Stick 4K Max with a Jellyfin 12.4 server on Linux and a small library. Android TV and other
  servers are untested.

Kinora is an independent project: it is not affiliated with or endorsed by the Jellyfin project, and does not use its
logo. Use it with your own media.

## Current limitations

This is a beta. Known gaps, all planned:

- **Settings** are still basic: no way to hide Home rows or clear the watch history.
- **Updates** are installed by hand: Kinora only tells you that a new version exists.
- **Network**: the explorer lists disk shares and folders only (no files, no hidden or administrative shares) and
  shows at most 1000 folders per location. Changing the folder rescans; watched status and progress are kept for the
  titles that are recognised again (they are stored by title, not by folder).
- **One source at a time**: a library is one folder; several folders are not merged.
- **Local storage on Android 11 and later** needs the *all files access*. Without it Kinora sees only the videos the
  system has already indexed, so a file just copied may appear late. Some TVs have no dedicated screen for it: look in
  the app's page in the system settings, under *Permissions → Files and media → Allow all the time* (the wording
  depends on the device).
- **USB drives**: which formats can be read depends on the device, and a FAT32 drive cannot hold files over 4 GB.
  USB drives on Fire TV sticks have not been tested.
- **Fixing a match:** a fix belongs to the source where it was made: it does not carry over to another folder or
  server, and removing the source deletes it. Renaming the file loses the fix. Files with the same title and year are one title and cannot
  be fixed separately, and when two files were matched to the same title automatically, a fix moves both.
- **Hidden titles** are hidden in Kinora only, not on your Plex or Jellyfin server. Correcting a title to one that
  is already hidden hides it too.
- **No other sources**: no NFS, WebDAV or UPnP/DLNA.
- **No external subtitle files** (`.srt`, `.ass`) yet; only subtitles embedded in the video file.
- **No automatic refresh-rate switching** (24 Hz / 50 Hz); 24p content plays on whatever mode the
  stick outputs.
- **Languages:** the interface is available in English (default), Italiano, Español, Deutsch and Français.
  The Spanish, German and French translations are machine-generated drafts awaiting review by native speakers.
  You can pick *System* or any of these languages in Settings > *Language / Lingua* (this changes the interface and, if the metadata
  language is *Same as the interface*, also the metadata, which are downloaded the first time a language is used).
  The language of the metadata fetched from TMDB (titles, overviews, genres, logos, age ratings) is a separate
  setting: *Settings > Library > External databases > TMDb > Metadata language*. The default is *Same as the interface* (the interface language
  really shown, not the device language: a device in German with the English interface gets English metadata); you can also pick
  Italiano, English, Español, Deutsch or Français. It is per profile. The first use of a language downloads all
  the metadata again (progress is shown as "Metadata x/y"); they are kept on the device, so going back to a
  language, for example by switching profile, only downloads what is missing. If a title is not found, or only with low confidence, in the chosen language,
  the search is retried once in the interface language (only when it differs from the chosen one).
  An existing library from an older version keeps Italian metadata until you choose another language.
- Title recognition works best with common naming conventions (`Movie Name (2019)`,
  `Show Name/Season 1/Show Name S01E02.mkv`); odd names may stay unmatched.
- Tested on a **Fire TV Stick 4K Max (Fire OS 7)** with a Windows PC as the SMB server; the local library had a
  first check on an Android 11 TV with a USB drive. Other devices and servers are expected to work but are untested. Dolby Vision output and HDR on the TV are not fully
  verified.
- Some rough edges: poster-cropped tiles can still show the title twice when TMDB has no poster without
  text for that title, and always on collection tiles (TMDB has no textless poster for collections).
- No telemetry, no ads and no Kinora account. Besides your SMB share (and, when you open the network folder screen, a
  search of your home network for computers with file sharing), the only network traffic is to TMDB
  (metadata and images, and what you type when you search for a title to fix a match); if you add a Plex source, to `plex.tv` (sign-in and server address) and to your Plex server
  (library and video; where enabled, the server also receives and records what you watch and your position, and
  Kinora reads the resume points saved there), both of
  which receive a random identifier created when you sign in; if you add a Jellyfin source, to your Jellyfin server
  only (a search of your home network to find it, then sign-in, library and video; it receives a random identifier and
  the name of the device and, where enabled, what you watch and your position, while Kinora reads the resume points
  saved there); and, unless you turn it off in Settings, to TheIntroDB for skip intro / recap and end-credits times
  (the request carries the show's TMDB id plus the season and episode number: no duration, no account and no
  TMDB key; as with any HTTPS request, the standard app User-Agent with the app name and version and your
  device's IP address are visible to the service). Turning the setting off also deletes the local cache of
  these answers.
  Since `v0.12.0-beta` there is also **GitHub**, to see if a new version exists:
  one request to `api.github.com`, automatically at most once a day (unless you turn *Check automatically* off in
  *About*) and when you press *Check for updates*. It carries no identifier and nothing about your library, profile
  or device model; GitHub sees your IP address and the app name and version.

## Getting started

### 1. Prepare your PC and the stick
Follow [docs/WINDOWS_AND_FIRE_TV_SETUP.md](docs/WINDOWS_AND_FIRE_TV_SETUP.md) (shared folder, dedicated user,
enabling ADB debugging on the stick).

### 2. Install
Download the APK from the [Releases](../../releases) page or build it yourself (below), then:

```bash
adb connect <stick-ip>:5555
adb install -r kinora-0.16.0-beta.apk
```

**To update**, install the newer APK over the current one in the same way: your data is kept. The latest release is
always at <https://github.com/AntonioR-dev/kinora-tv/releases/latest>; on the TV you can also open that address in
a downloader app and install the APK.

### 3. Add your TMDB key
On first launch, create a profile (or continue as Guest).

Kinora does not ship with a TMDB key. Create a free account at <https://www.themoviedb.org>, request an
API key (*Settings → API*), then in Kinora open **Menu → Settings → Library → External databases → TMDb → Enter key** and paste the
**API Key (v3)**. Without a key the library still works, but without posters and metadata.

### 4. Choose your videos
- **From a computer or NAS:** **Menu → Network**: pick the PC, sign in (or use guest access), browse to
  your videos folder and press **Use as library folder**.
- **From this device or a USB drive:** **Menu → Settings → Library → Local library**: allow access, browse to your
  videos folder and press **Use as library folder**.
- **From a Plex server:** see [Plex support](#plex-support).
- **From a Jellyfin server:** see [Jellyfin support](#jellyfin-support).

Let the first scan finish.

## Building from source

Requirements: JDK 17, Android SDK (platform 37, build-tools 36). The SDK path goes in `local.properties`.

```bash
./gradlew testDebugUnitTest      # unit tests
./gradlew assembleDebug          # debug APK
./gradlew assembleRelease        # release APK (needs your own signing configuration)
```

Developers may add `tmdb.apiKey=<your key>` to `local.properties` to embed a development key in
**debug and profile** builds. Release builds never contain a key, and `local.properties` is git-ignored.

## Roadmap

Next steps, in rough order:

1. **Localization:** native-speaker review of the Spanish, German and French drafts, and further languages on request.
2. **Network screen:** better diagnostics.
3. **Settings:** many more options.

Further ideas: external subtitle files, vertical position and font of the subtitles, automatic refresh-rate matching, more source
types, trailers.

## Credits and third-party software

Kinora stands on the shoulders of many open-source projects. Thank you!

- **[NOVA Video Player](https://github.com/nova-video-player)** (and its ancestor Archos Video Player) —
  the network host discovery (`HostScanner`) and the file-name parsing rules that identify movies and TV
  shows are derived from its Apache-2.0 code (`aos-FileCoreLibrary`, `aos-MediaLib`); its test cases are
  used in our unit tests. See [NOTICE](NOTICE) for the exact files and commits.
- **[AndroidX Media3 / ExoPlayer](https://github.com/androidx/media)** — playback engine (Apache-2.0).
- **[Jellyfin](https://github.com/jellyfin/jellyfin-androidx-media)** `media3-ffmpeg-decoder` — FFmpeg audio
  decoder extension for DTS and other formats (**GPL-3.0**, which is why Kinora is GPL-3.0 too).
- **[smbj](https://github.com/hierynomus/smbj)** — SMB2/3 client library (Apache-2.0).
- **[Coil](https://coil-kt.github.io/coil/)** — image loading (Apache-2.0).
- **[OkHttp](https://square.github.io/okhttp/)**, **kotlinx.serialization**, **kotlinx.coroutines**,
  **Jetpack Compose** and **Compose for TV (`androidx.tv:tv-material`)** (Apache-2.0).
- **[Inter](https://rsms.me/inter/)** typeface by Rasmus Andersson (SIL Open Font License 1.1).
- **[Bouncy Castle](https://www.bouncycastle.org)**, **[mbassador](https://github.com/bennidi/mbassador)** and
  **[SLF4J](https://www.slf4j.org)** (MIT), **Protocol Buffers** (BSD 3-Clause), **Guava** and **Accompanist**
  (Apache-2.0), used by the libraries above.
- Icons are original, drawn in the spirit of Google's
  [Material Symbols](https://github.com/google/material-design-icons) (Apache-2.0).
- **[TMDB](https://www.themoviedb.org/)** — all metadata and artwork.
- **[TheIntroDB](https://theintrodb.org)** — community-contributed intro, recap and end-credits timestamps.

*This product uses the TMDB API but is not endorsed or certified by TMDB.*

The visual design is inspired by Apple TV's tvOS interface. Kinora is an independent project and is **not
affiliated with or endorsed by Apple, Amazon, Netflix, Plex, Jellyfin or any other company** mentioned here.

## License

Kinora is released under the **GNU General Public License v3.0** — see [LICENSE](LICENSE). Third-party notices are
in [NOTICE](NOTICE); the full texts of the other licences are in [docs/licenses](docs/licenses).

## Project documents

- [PLAN.md](PLAN.md) — development plan and log (testing notes, measurements, decisions).
- [docs/UI_DESIGN.md](docs/UI_DESIGN.md) — visual design and component specifications.
- [docs/LIBRARY_PLAN.md](docs/LIBRARY_PLAN.md), [docs/METADATA_PLAN.md](docs/METADATA_PLAN.md),
  [docs/BUFFERING_PLAN.md](docs/BUFFERING_PLAN.md) — design notes for the library, metadata and buffering work.
