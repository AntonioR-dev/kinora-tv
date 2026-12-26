# UI design plan: 4K, tab bar, 16:9 tiles, new player (Opus, 3 Dec 2026)

Plan and style by Opus; code written by Sonnet agents in waves. References are in `docs/reference/`
(appletv-barra-menu, appletv-righe-orizzontali, appletv-player-sottotitoli, appletv-player-velocita).
The original plan text follows below.

> Reference screenshots (docs/reference) are local only and not part of the repository.

---

# Kinora: plan for the 4K UI pass, Apple‑TV‑style top bar, 16:9 tile trial and new player UI

The plan covers all four requests. The main points:
- **The UI cannot be rendered at 4K.** It is drawn at 1920×1080 and upscaled; only the video is 4K. "4K optimisation" here means requesting images at the right size and making text easier to read.
- **The 16:9 tiles need new data.** Today we store only one backdrop, which may have the title printed on it. A data task must fetch a backdrop without text before any tile qualifies.
- **The player gets new controls drawn in Compose over the existing video view.** `PlayerScreen.kt` is changed only in the final integration task.

Nothing was edited; this is read-only planning.

Path roots used below (relative to the repository root):
- `SRC` = `app/src/main/java/it/homecinema/tv`
- `RES` = `app/src/main/res`
- `TEST` = `app/src/test/java/it/homecinema/tv`

---

## (A) Visual spec

Base layout is 960×540 dp at 2 px per dp. The safe margins (48 dp at the sides, 27 dp top and bottom) are unchanged.

### New theme values (`SRC/ui/theme/Theme.kt`, owned by wave 0)

| Name | Value | Use |
|---|---|---|
| `BarGlass` | `Color(0xC71C1C1E)` (Dark at 78%) | Tab-bar pill, burger button, status pill |
| `BarGlassFocused` | `Color(0xE63A3A3C)` | Bar container while the tab row has focus |
| `PopupGlass` | `Color(0xE62A2A2C)` | Player menus, notices, error card |
| `GlassStroke` | `Color(0x1AFFFFFF)` | 1 dp outline on glass |
| `Buffered` | `Color(0x73FFFFFF)` | Buffered part of the player bar |

Legibility changes:
- `bodySmall` goes from 12 sp to **13 sp** Regular, line height 18 sp.
- `onSurfaceVariant` goes from `#C7C7CC` to **`#D1D1D6`**.
- Reason: grey 12 sp text gets soft after the 2× upscale.

Reminder: the Home column adds up to exactly 540 dp (27 + 44 + 25 + 184 + 10 + 250; the 44 dp top band holds the 36 dp bar plus an 8 dp spacer).

### Style review (Dec 2026)

Type scale tightened: `displaySmall` 36, `headlineMedium` 26, `titleLarge` 20, `titleMedium` 17 (the rest unchanged). Sizes live in `ui/theme/Dimens.kt`:

| Token | Value | Used by |
|---|---|---|
| `ChromeHeight` | 36 dp | tab bar, burger, status pill, view toggle, detail round buttons |
| `ChromeInset` | 3 dp | frame around tabs / toggle bubbles |
| `ChromeInnerHeight` | 30 dp | tab, toggle bubble |
| `ChromeIconSize` / `ChromeInnerIconSize` | 18 / 16 dp | burger / toggle icons |
| `ChromeTabPadding` | 18 dp | tab horizontal padding |
| `GlassStrokeWidth` | 1 dp | glass outlines |
| `TopBandHeight` | 44 dp | Home band reserved for the bar |
| `ActionHeight` / `ActionIconSize` / `ActionPaddingH` | 40 / 18 / 22 dp | `PillButton`, `RoundIconButton` default |

Focus chips: 12 sp SemiBold, padding 10×4. The detail-page cast keeps its y (spacer 56 + 8 dp on the movie page, literal 224 dp slide on the show page).

### 1. 4K / images

Every image is requested at exactly its box size × 2 px. Never request above that.

Each TMDb size tier becomes one named constant in `TmdbImages`, so any change can be undone in one line.

| Use | Box (dp) | Decode (px) | TMDb tier |
|---|---|---|---|
| Grid poster | 106×159 | 212×318 | w342 (unchanged) |
| Home row poster | 112×168 | 224×336 | w342 (unchanged) |
| List large poster | 280×420 | 560×840 | **w780** (was w500, which was upscaled 1.12×) |
| Hero / detail / player logo | ≤420×140 | bound **840×280** | **original** (was w500, upscaled up to 1.7×; the most visible softness) |
| Tile logo (new) | ≤119×42 | bound 240×84 | **w300** |
| 16:9 tile art (new) | 198×111 | 396×222 | w780 of the textless backdrop |
| Cropped poster in a 16:9 tile (11 Dec) | 198×111 | ~396×594 (deliberate exception to "box × 2": decoded whole, cropped at draw time) | **w500** |
| Episode still / Continue tile | 208×117 | 416×234 | **original** (was w300, upscaled 1.4×) |
| Continue tile, backdrop fallback | 208×117 | 416×234 | w780 (unchanged) |
| Full-screen backdrop | 960×540 | 1280×720 | w1280 (**unchanged**, see B) |
| Soft backdrop | 160×90 | 160×90 | w300 (unchanged) |
| Cast | 96 | 192 | w185 (unchanged) |

Logos keep `DarkLogoTintTransformation`. Because of the transformation they are software bitmaps: about 0.9 MB each at 840×280 and 80 KB each at 240×84.

### 2. Top bar (`SRC/ui/components/TopBar.kt`)

The `TabRow` stays; it gives tested focus restore and pill animation. The signature of `TopBar` does not change.

**Size: the bar is 36 dp tall** (`ChromeHeight`), inside the 44 dp top band of Home (an 8 dp spacer follows it, so the rows below do not move). At 48 dp the Home rows get clipped.

Container:
- `TabRow` modifier: `.background(BarGlass, CircleShape).border(1.dp, GlassStroke, CircleShape).padding(3.dp)`, with `containerColor = Transparent`.
- While the row has focus the container fill becomes `BarGlassFocused` and the outline becomes `Light` at 35%, animated over 150 ms. tv-material can't scale tabs, so this is how focus on the bar shows.

Tabs:
- 30 dp tall (`ChromeInnerHeight`), 18 dp horizontal padding.
- Text: plain `labelLarge` (14 sp), SemiBold.

Tab states:

| State | Pill | Text |
|---|---|---|
| Idle | none | Light at 80% |
| **Selected, focus elsewhere** | faint pill (`PillIndicator inactiveColor = SelectedFaint`) | `Light` |
| Focused (tabs select on focus, so focused is always selected) | Light 100% (`activeColor = Light`) | `Dark` |

The content colours: `selectedContentColor = Light` (faint pill) and `focusedSelectedContentColor = Dark` (solid pill).

Burger button:
- A private 36 dp circle in `TopBar.kt` (18 dp icon), filled with `BarGlass` and `GlassStroke`.
- Focused: Light fill, Dark icon, scale 1.05.
- `RoundIconButton` in `Buttons.kt` is separate (default size 40 dp, `ActionHeight`).

Status line (`SRC/ui/library/LibraryStatusLine.kt`, compact branch only):
- The text sits in a 36 dp tall pill (`ChromeHeight`), centred: `.height(36.dp).background(BarGlass, CircleShape).border(1.dp, GlassStroke, CircleShape).padding(horizontal = 14.dp)`, `labelLarge`.
- Text colour `Light` at 85%.
- The pill only appears when there is text.

Blur: not possible on API 28 (no `RenderEffect`). The solid 78% glass gives about 6:1 contrast even over a white backdrop, measured for 80% text on the pill.

### 3. Horizontal 16:9 view ("Tiles")

**Eligibility** (pure function): the entry is a single title (`GridEntry.Single`) **and** it has `wideArtUrl` (a textless backdrop) **and** `logoSmallUrl`.
- Collections have no logo, so they are never eligible.
- Unmatched titles have no metadata, so they are never eligible.
- ~~Posters are never cropped.~~ Superseded on 11 Dec 2026: entries without backdrop and logo show the poster **cropped** in the same 16:9 tile (see the follow-up at the end).

**Layout:** `LazyVerticalGrid(GridCells.Fixed(28))`, grid spacing 0.
- Gaps come from 9 dp padding inside each cell; `contentPadding` is horizontal 39 dp, vertical 16 dp.
- Wide tile: span 7, so 4 per row; tile 198×111 dp.
- Fallback poster: span 4, so 7 per row; poster about 105×158 dp. Its request is fixed at **212×318 px** so it shares the cache with the normal grid.
- Rows are 24 dp apart.
- The header row (count · selected title and year) is the same as in the grid view.

**Order (default fallback A, superseded on 11 Dec 2026: one alphabetical list, no "Other titles" header, see the follow-up at the end):**
1. All eligible titles, alphabetical.
2. A header cell "Other titles" spanning all 28 columns: `titleMedium` 17 sp, Light at 80%, 12 dp top padding, not focusable.
3. The remaining entries as posters (with the collection badge), alphabetical.

If there are no wide tiles, the header is omitted. If everything is eligible, there are no posters.

**Wide tile (`SRC/ui/components/WideArtCard.kt`):**
- tv `Card` with 10 dp corners, focus scale 1.08, 2 dp `Light` focus border (same as `WideCard`).
- Image: backdrop with `Crop`, 150 ms crossfade.
- Bottom scrim via `drawBehind`: vertical gradient, transparent at 40% of the height to black at 55% at the bottom.
- Logo: `TitleLogo`-style box, at most 60% × 38% of the tile (119×42 dp), aligned bottom-start with 10 dp padding, no crossfade, dark-logo tint.
- If the logo fails to load, show the title as text: `titleSmall` SemiBold, 2 lines.
- No title under the tile.

**Focus in the wide grid:**
- Down from the tab goes to the first cell.
- Up from first-row cells goes to the tab; the **last cell of the first row** goes up to the toggle.
- Coming down from the toggle lands on the last cell of the first row.
- Everything else uses normal geometry.
- Focus restore uses the view's own key→index map; the header shifts indices.

**View toggle (`SRC/ui/components/ViewToggle.kt`):**
- Still one focusable element; a 96×36 dp pill (`BarGlass` + `GlassStroke` border, 3 dp inset) with three 30 dp bubbles and 16 dp icons: list, grid, `ic_view_wide`.
- OK or MENU cycles List → Grid → Tiles → List.
- The choice is saved per section.

**Home rows:** unchanged for now (the user asked for grids only).

**Home row focus:** Up/Down between Home rows lands on the card of the destination row whose horizontal centre is closest to the current card's centre (each row keeps its own scroll; `RowFocus`, Apple TV style). Off-screen cards are ignored unless none are visible. The destination row does not re-scroll unless the card is clipped. Left/Right are left to Compose.

### 4. Player UI

New files only, drawn in Compose over the `PlayerView`, which keeps its `SurfaceView`. The built-in media3 controller is turned off.

**Menus are drawn inside the same `Box`. Never use `Popup` or `Dialog`:** each adds a window layer over the 4K HDR surface and risks losing overlay composition.

**Scrims** (only while controls are visible, drawn with `drawBehind`):
- Top: 0–150 dp, black 60% fading to 0.
- Bottom: from y 300 transparent, to 50% at y 420, to 80% at y 540.

**Top-left logo:** only when `info.logoUrl != null`.
- Uses the same request as `ComponentImages.logo`, so it hits the cache from the detail screen.
- Box at most 280×96 dp, at x 48 / y 32, aligned top-start.
- Never text up there.

**Title block** (bottom-left, x 48, max width 540 dp, its bottom edge at y 444):
- Episode: a small line "Show · S1 E3" (15 sp Medium, Light at 80%), 2 dp gap, then the episode title in 26 sp Bold Light (`headlineMedium`), one line with ellipsis.
- Movie: just the title, 26 sp Bold.
- Browser (file name without extension): 20 sp SemiBold.

**Button row** (right-aligned to x 912, vertically centred on the last title line, about y 428):
- Four 40 dp circles with 10 dp gaps and 22 dp icons, left to right: **Speed** (`ic_speed`), **Subtitles** (`ic_subtitles`), **Audio** (`ic_audio`), **Aspect ratio** (`ic_aspect_ratio`).
- Idle: transparent, icon Light at 85%.
- Focused: Light circle, Dark icon, scale 1.1.
- Owner of an open menu: Light at 22% circle, Light icon.

**Progress bar:**
- Spans x 48–912 at y 458–462 (4 dp). With focus on the bar it grows to 8 dp (y 456–464) over 150 ms.
- Fully rounded. Track `Track` (white 30%), buffered `Buffered`, played `Light`.
- Playhead marker (bar focused): 4×16 dp Light.
- While scrubbing: a target marker 4×20 dp, and the span from the current position to the target in Light at 55%.
- Scrub "preview" is the moving marker and time label only. Thumbnails can't be pulled from an SMB stream.

**Time row** (top at y 472):
- Elapsed time: 13 sp SemiBold with tabular figures (`fontFeatureSettings = "tnum"`), centred under the playhead and clamped to the bar ends. When paused it is followed by a 12 dp `ic_pause` (as in the speed reference).
- While scrubbing, it shows the target time.
- Remaining time right-aligned, Light at 80%, using U+2212: "−1:05:49".
- The tab row ("Info", "Episodes") sits below the times, from y 500 to 526.

**Menus:**
- 240 dp wide, 18 dp corners, `PopupGlass` with 1 dp `GlassStroke`, 8 dp vertical padding.
- Header: uppercase, 12 sp SemiBold, letter spacing 0.8 sp, Light at 55%, padding 16 dp horizontal / 8 dp top / 6 dp bottom.
- Items: 38 dp tall, 15 sp Medium, Light at 90%, 16 dp horizontal padding, 18 dp `ic_check` at the end for the current item.
- **Focused item:** solid Light pill, 12 dp corners, Dark text and check, extending 6 dp past the menu sides (as in the reference).
- At most 7 visible rows; a `LazyColumn` keeps the focused item in view.
- Position: bottom edge 12 dp above the button row (about y 396); right edge on the owner button's right edge, clamped to x ≤ 912.
- Animation: in over 160 ms (alpha 0→1, scale 0.94→1, origin bottom-right); out over 100 ms.

**Notices** (top-centre pill at y 32):
- `PopupGlass`, 36 dp tall, 18 dp horizontal padding, 14 sp Medium.
- Audio not supported: existing `error_audio`, shown 8 s.
- Speed not available: 4 s.

**Error:**
- Centred card 520 dp wide, `PopupGlass`, 18 dp corners, 24 dp padding.
- Title `player_error_title` (18 sp SemiBold); body: the code, then `player_error_hint` (14 sp).
- Controls are suppressed.

**Buffering:** a 44 dp ring (3 dp Light stroke, 270° arc) rotating once every 900 ms. Shown only after 400 ms of `STATE_BUFFERING` with `playWhenReady`.

**Visibility:**
- Fade 220 ms; the bottom block slides 16→0 dp.
- Auto-hide 5 s after the last key while playing, with focus on the bar or buttons and no seek pending.
- Never auto-hide while paused or with a menu open.

**Subtitles:** while controls are visible, the subtitle view is lifted with `translationY` (not with `setBottomPaddingFraction`); when the controls hide it goes back to 0.

**Position ticker:** only while controls are visible, every 500 ms, in a small isolated composable. The position is read in the draw phase and in the two time `Text`s only.

**Tabs "Info" / "Episodes" and "Next episode":** done, see the last section ("Follow-up: Info / Episodes tabs and Next episode in the player"). Down from the bar opens a panel with Info (plot, video/audio/subtitles in use) and, for series, Episodes; in the last 40 s of an episode a card offers the next one.

---

## (B) Decisions and rationale

1. **UI resolution is a hard 1080p ceiling.**
   - The logical display (`wm size` override 1920×1080, density 320) is set by Fire OS. An Android 9 app can't render its window at 4K.
   - Even if it could, the stick's GPU filling 4× the pixels would break the 25 ms p90 target.
   - The video `SurfaceView` goes to the hardware video plane at native resolution, so playback is 4K.
   - So "4K optimisation" means: exact ×2 image sizes, logos and stills from bigger sources, slightly larger and brighter small text, no lines thinner than 1 dp (2 px).

2. **No display-mode switch (`preferredDisplayModeId`), on condition.**
   - The modes offered have no 23.976/24 Hz, and `Surface.setFrameRate` needs API 30. A switch would gain only 50 Hz for 25/50 fps content, at the cost of a 1–3 s HDMI blackout. Switching to a 1080p mode would downscale 4K video.
   - **This decision holds only if the device check confirms the active mode is 3840×2160.** If the stick is actually in a 1080p mode, video is being downscaled and the decision flips: request the 4K mode while playing.
   - 50 Hz matching for 25 fps Italian series is an open question for later.

3. **Full-screen backdrops stay at w1280 decoded to 1280×720.**
   - There is no TMDb tier between w1280 and `original`. A 1920×1080 decode costs 8.3 MB against 3.7 MB, times about 3 bitmaps during crossfade and preload (+14 MB), plus 1–3 MB per download.
   - The image sits under an 85% scrim on the left and a bottom gradient, so the 1.5× upscale is barely visible.
   - Can be A/B tested on the device later by changing one constant.

4. **Logos from `original` (bound 840×280), stills from `original`, list poster from w780, tile logos from w300.** These were the visibly upscaled cases. Each is a single constant; go back to w500 / w300 if the device shows a PSS or frame-time regression.

5. **Textless backdrop data.**
   - `backdrop_path` can have the title printed on it; drawing a logo on top would show the title twice.
   - New field `textlessBackdropPath`, chosen by a pure `BackdropPicker` from `images.backdrops` (already returned because `include_image_language=it,en,null`, but currently not parsed).
   - Rules: language null, blank or "xx"; aspect ratio 1.6–1.9; width ≥ 1280. The primary backdrop wins if it qualifies; otherwise highest vote average, then vote count, then width.
   - **Hero and detail backdrops will also prefer it** (`textless ?: primary`), since both draw a logo on top.
   - `MetaSchema.CURRENT` goes to 3, which makes about 63 detail-only requests once, with no searches. **The bump lives in the data task, next to the parser**, so a parser bug can't stamp every title as schema 3 with an empty field that is never refetched.

6. **Fallback for titles without the art, default A: two sections**, eligible titles as wide tiles, then "Other titles" with vertical posters.
   - It is the only option that honours both of the user's rules ("16:9 only with backdrop AND logo", "never adapt posters").
   - Cost: collections and the few titles without art move below the wide section, so strict A–Z order is broken.
   - Options B and C are listed in (F) for the user to choose at the demo.
   - A log line `wide eligible n/m` per section shows real coverage.

7. **The selected tab is a solid Light pill always**, as the user asked. Focus on the bar shows through the container brightening (`BarGlassFocused` plus an outline), because tv-material can't scale tabs.

8. **Player: keep `PlayerView`** (needed for HDR) with the controller off, and draw the controls in Compose with **virtual focus**.
   - One focusable Compose root handles every D-pad key through a pure reducer; buttons and menus are highlighted from state.
   - The Android `View` never takes focus (`isFocusable = false`, `descendantFocusability = FOCUS_BLOCK_DESCENDANTS`, no `requestFocus`).
   - Deterministic, unit-testable, and the `SurfaceView` can't steal keys.

9. **One mechanism for the Back key.**
   - The overlay root consumes Back on KeyDown whenever a menu, the controls or a pending seek is showing, and swallows the matching KeyUp (same `pressed` pattern as `CatalogPane`).
   - With controls hidden it doesn't consume Back, so `FilmApp`'s `BackHandler` closes the video.
   - `BackHandler(enabled = controlsVisible)` is removed from `PlayerScreen`.

10. **Seeking accumulates and commits once.**
    - Every seek reopens the SMB file, and `close()` can take up to 0.7 s.
    - Left/Right and media FF/RW move a target position. One `seekTo` happens 700 ms after the last step, or immediately on centre.
    - One step on the first press and then every 3rd key repeat.
    - Step size: steps 1–4 are −10 s / +30 s; steps 5–12 are ×3; from step 13 on, ×6.
    - The target is clamped to [0, duration − 1 s].
    - **This replaces the "one jump every 8 repeats" behaviour already tested on the stick, so it needs retesting.**

11. **Track menus build exactly the parameter shapes that `chosenText` / `applyTrackChoice` already read** (same as media3's `PlayerControlView`). Always set them by assigning `player.trackSelectionParameters`, so `onTrackSelectionParametersChanged` fires and saving keeps working.

    | Choice | Parameters |
    |---|---|
    | Audio track | `setOverrideForType(TrackSelectionOverride(group, i)).setTrackTypeDisabled(AUDIO, false)` |
    | Subtitle track | `setOverrideForType(...).setTrackTypeDisabled(TEXT, false)` |
    | "None" | `clearOverridesOfType(TEXT).setTrackTypeDisabled(TEXT, false).setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())` |

    - No "Auto" item, to keep parity with the semantics that were tested.
    - Check marks: "None" is checked when there is no text override and the ignored flags include non-forced; otherwise the track selected in `currentTracks`.
    - Unsupported tracks are hidden.

12. **Speed menu:** 2× / 1.5× / 1.25× / 1× / 0.75× / 0.5×, not saved between playbacks.
    - With AC3 passthrough the audio sink can't change speed.
    - After choosing a speed, read it back from `onPlaybackParametersChanged` / `playbackParameters`. If it settles back to 1.0 within 1 s, show `player_speed_unavailable` and check 1×.
    - **To be verified on the device** with both AC3 passthrough and DTS via FFmpeg. It is an acceptance check, not a promise.

13. **Aspect ratio menu:** Fit (`RESIZE_MODE_FIT`), Fill (`ZOOM`), Stretch (`FILL`). Applied to `PlayerView.resizeMode`, not saved.

14. **Player metadata:** `Screen.Playback(entry, ref, startMs, info: PlaybackInfo? = null)`. Playback launched from the Browser passes null, and the overlay uses the file name.

---

## (C) Tasks by wave

Shared rules:
- No commits.
- UI strings in per-area files.
- `strings.xml` is not touched; existing `error_playback` / `error_audio` are reused.
- Test command: `JAVA_HOME="$(/usr/libexec/java_home -v 17)" ./gradlew :app:testDebugUnitTest assembleDebug`.
- **Nobody except wave 2 touches** `SRC/ui/player/PlayerScreen.kt`, `SRC/ui/FilmApp.kt`, `SRC/MainActivity.kt`, `SRC/data/smb/ReadAhead.kt`, `SRC/data/smb/SmbDataSource.kt`, `RES/layout/player_view.xml`.

### Wave 0 — W0 Foundations (one agent)

**Owns:**
- `SRC/ui/theme/Theme.kt`
- `RES/drawable/ic_speed.xml`, `ic_pause.xml`, `ic_check.xml`, `ic_aspect_ratio.xml`, `ic_view_wide.xml` (Material Symbols Rounded, Apache 2.0, 24 dp viewport)
- `SRC/library/model/Library.kt`
- `SRC/library/tmdb/TmdbImages.kt`
- `SRC/ui/catalog/CatalogModels.kt`
- new `SRC/ui/player/PlaybackInfo.kt`
- tests: `TEST/library/tmdb/TmdbImagesTest.kt`, `TEST/ui/catalog/CatalogMapperTest.kt` (URL assertions only), `TEST/library/model/LibraryCompatTest.kt`, new `TEST/ui/player/PlaybackInfoTest.kt`

**Does:**
- Adds the colours and typography from (A).
- `MovieMeta` and `ShowMeta` get `val textlessBackdropPath: String? = null`. The default is required, or the saved library file becomes unreadable. **Do NOT bump `MetaSchema`.**
- `TmdbImages`: named size constants; `logo` → original; `posterLarge` → w780; new `logoSmall` (w300) and `stillLarge` (original). `backdropMedium` (w780) is reused for tile art.
- `CatalogItem` gets, at the end with defaults: `val wideArtUrl: String? = null` and `val logoSmallUrl: String? = null`.
- `PlaybackInfo`:
  ```kotlin
  data class PlaybackInfo(val title: String, val subtitle: String? = null, val logoUrl: String? = null) {
      companion object {
          fun movie(item: CatalogItem): PlaybackInfo
          fun episode(show: CatalogItem, ep: EpisodeUi): PlaybackInfo // title = ep.title ?: shortCode; subtitle = "Show · S1 E3"
          fun file(name: String): PlaybackInfo                        // name without extension
      }
  }
  ```

**Done when:** build and tests are green, and the compat test reads an F4 library that lacks the new field.

### Wave 1 — four tasks in parallel

**A. TMDb data and mapper**

Owns:
- `SRC/library/tmdb/TmdbDto.kt` (`ImagesDto.backdrops: List<ImageDto> = emptyList()`)
- `SRC/library/tmdb/TmdbHttpApi.kt`
- new `SRC/library/tmdb/BackdropPicker.kt`
- `SRC/library/model/Library.kt` (**only** `MetaSchema.CURRENT = 3` and its KDoc; sequential after W0)
- `SRC/ui/catalog/CatalogMapper.kt`, `SRC/ui/catalog/CatalogImages.kt`
- tests: `TmdbHttpApiTest`, `MetadataRefreshTest`, `MetadataEnricherTest`, `LibraryCompatTest` (literal schema numbers), `CatalogMapperTest`, new `BackdropPickerTest`
- fixtures `movie_detail_full.json` and `tv_detail_full.json` (add `backdrops`)

Does:
- Fills `textlessBackdropPath`.
- In the mapper: `wideArtUrl`, `logoSmallUrl`, `backdropUrl` / `backdropSmallUrl = textless ?: primary`, and stills via `stillLarge` (episodes and Continue).

Done when:
- A fixture with null-language backdrops produces a non-null `textlessBackdropPath` and `metaSchema == 3`.
- Schema-2 items trigger one detail call and no search.

**B. Top bar**

Owns: `SRC/ui/components/TopBar.kt`, `SRC/ui/library/LibraryStatusLine.kt` (compact branch only).

Does: implements spec (A)2. The signature stays the same, the height stays 44 dp, and `focusRestorer` / `selectedTabFocus` are unchanged.

Done when: the focus paths still behave the same (tab ↔ content, burger, Back to tab, Back on HOME exits), and the status pill appears only during scan or problems.

**C. Catalog "Tiles" view**

Owns:
- new `SRC/ui/catalog/CatalogView.kt`
- new `SRC/ui/library/WideLayout.kt` (pure) and `SRC/ui/library/WideGrid.kt`
- new `SRC/ui/components/WideArtCard.kt`
- `SRC/ui/components/ComponentImages.kt` (logo bound 840×280; new `logoSmall(ctx, url)` 240×84 with tint; `wideArt(ctx, url)` 396×222)
- `SRC/ui/components/ViewToggle.kt`, `SRC/ui/library/ViewPrefs.kt`, `SRC/ui/library/CatalogPane.kt`
- `SRC/ui/home/HomeScreen.kt` (catalog wiring only)
- `RES/values/strings_catalog.xml`, `RES/values/strings_components.xml`
- tests: new `TEST/ui/library/WideLayoutTest.kt` and `TEST/ui/catalog/CatalogViewTest.kt`; extend `TEST/ui/library/CatalogPaneLogicTest.kt`

Interfaces:
```kotlin
enum class CatalogView { LIST, GRID, WIDE; fun next(): CatalogView
    companion object { fun resolve(stored: String?, legacyList: Boolean?): CatalogView } } // legacy true → LIST, otherwise GRID
// ViewPrefs: new string keys "movie_view" / "show_view"; the old booleans are read only as a fallback, never rewritten
fun view(section: MediaType): Flow<CatalogView>; suspend fun set(section: MediaType, view: CatalogView)
sealed interface WideCell { val key: String
    data class Wide(val entry: GridEntry.Single, val imageUrl: String, val logoUrl: String) : WideCell
    data class Poster(val entry: GridEntry) : WideCell
    data object OthersHeader : WideCell }
data class WideLayout(val cells: List<WideCell>, val firstRowCount: Int) { fun indexOf(key: String): Int?; fun span(cell: WideCell): Int }
object WideLayouts { const val TOTAL = 28; const val WIDE = 7; const val POSTER = 4
    fun eligible(e: GridEntry): WideCell.Wide?; fun of(entries: List<GridEntry>): WideLayout }
// CatalogPane: replace isList/onToggle with view: CatalogView, onViewChange: (CatalogView) -> Unit
```

`CatalogPane` changes:
- A third `rememberLazyGridState` for the wide grid.
- A key→index map per view.
- `InitialFocus(restore, key = view, …)`.
- MENU cycles `view.next()`.
- Back scrolls the active view to the top.
- Logs `Log.i("FilmUi", "wide eligible n/m <section>")` once per layout.

`CollectionGridScreen` and `LibraryGrid` are unchanged.

Strings:
- `catalog_others_header` = "Other titles"
- `cmp_view_wide_active` = "Tiles view"

Done when: there are 3 views; the choice survives a restart; an old boolean `true` opens as list; Back from a detail screen returns focus to the same tile in the wide view.

**D. Player UI (new files only)**

Owns:
- `SRC/ui/player/PlayerTime.kt`, `SeekAccumulator.kt`, `PlayerInput.kt`, `TrackMenus.kt`, `PlayerUiState.kt`, `PlayerOverlay.kt`, `PlayerProgressBar.kt`, `PlayerMenus.kt`
- `RES/values/strings_player.xml`
- `RES/layout/player_surface.xml`: copy of `player_view` plus `app:use_controller="false"`, `app:show_buffering="never"`, `android:focusable="false"`, `surface_view`
- tests under `TEST/ui/player/`

Interfaces:
```kotlin
object PlayerTime { fun format(ms: Long): String          // <1 h "32:15", ≥1 h "1:05:49"
                    fun remaining(posMs: Long, durMs: Long): String? } // "−1:05:49" (U+2212); unknown duration → null
class SeekAccumulator(backMs: Long = 10_000, fwdMs: Long = 30_000) {
    val targetMs: Long?; fun step(dir: Int, repeatCount: Int, positionMs: Long, durationMs: Long): Boolean // false = repeat skipped
    fun commit(): Long?; fun cancel(); companion object { fun stepMs(dir: Int, stepInBurst: Int, backMs: Long, fwdMs: Long): Long } }
enum class PlayerButton { SPEED, SUBTITLES, AUDIO, ZOOM }
sealed interface PlayerFocus { data object Hidden; data object Bar; data class Button(val b: PlayerButton); data class Menu(val b: PlayerButton, val index: Int); data object SubtitleDelay /* delay adjust mode */ }
enum class PlayerKey { CENTER, LEFT, RIGHT, UP, DOWN, BACK, FAST_FORWARD, REWIND }
sealed interface PlayerEffect { data object TogglePlay; data class Scrub(val dir: Int); data object CommitScrub; data object CancelScrub
    data class Select(val b: PlayerButton, val index: Int); data object RestartHideTimer
    data class AdjustSubtitleDelay(val dir: Int, val repeat: Int); data object CommitSubtitleDelay }
data class InputContext(val scrubbing: Boolean, val menuSize: Map<PlayerButton, Int>, val menuChecked: Map<PlayerButton, Int>,
    val lastButton: PlayerButton, val hasError: Boolean, /* … */ val subtitleDelayRow: Int = -1, val keyRepeat: Int = 0)
data class Reduction(val focus: PlayerFocus, val effects: List<PlayerEffect>, val consumed: Boolean)
object PlayerInput { fun reduce(focus: PlayerFocus, key: PlayerKey, ctx: InputContext): Reduction }
data class MenuItem(val label: String, val checked: Boolean, val value: String? = null) // value (e.g. "+0.3 s") replaces the check mark
object TrackLabels { fun audio(spec: TrackSpec, dupLang: Boolean, s: LabelStrings): String; fun text(spec: TrackSpec, s: LabelStrings): String }
// language name via Locale(lang).getDisplayLanguage(Locale.ENGLISH), capitalised; "ita" works too;
// codec from MIME (ac3 "Dolby Digital", eac3 "Dolby Digital Plus", true-hd "Dolby TrueHD", dts "DTS", dts-hd "DTS-HD", aac "AAC");
// channels 1 Mono, 2 Stereo, 6 "5.1", 8 "7.1"; audio "Italian · DTS 5.1"
internal fun audioOptions(tracks: Tracks): List<Pair<TrackSelectionOverride, TrackSpec>>
internal fun textOptions(tracks: Tracks): List<...>
internal fun selectAudio(player: Player, o: TrackSelectionOverride); internal fun selectText(...); internal fun selectTextOff(player: Player)
internal fun textOffChecked(params: TrackSelectionParameters): Boolean
object SpeedMenu { val SPEEDS = listOf(2f, 1.5f, 1.25f, 1f, 0.75f, 0.5f); fun label(f: Float): String /* "1.5×" */; fun indexOf(f: Float): Int }
enum class ZoomMode(val resizeMode: Int) { FIT, ZOOM, FILL }
@Stable class PlayerUiState(player: Player, scope: CoroutineScope) { val focus: PlayerFocus; val visible: Boolean; val consumesBack: Boolean
    fun onKey(e: androidx.compose.ui.input.key.KeyEvent): Boolean  // D-pad + Back (KeyDown acts, KeyUp swallowed when its Down was ours)
    fun onMediaKey(keyCode: Int, repeatCount: Int)                  // FF/RW → accumulator; shows the bar
    fun show() }
@Composable fun rememberPlayerUiState(player: Player): PlayerUiState
@Composable fun PlayerOverlay(player: Player, ui: PlayerUiState, info: PlaybackInfo, error: String?, audioUnsupported: Boolean,
    onZoom: (ZoomMode) -> Unit, modifier: Modifier = Modifier) // focusable root with focusRequester; requests focus on start and ON_START
```

Reducer table:

| Focus | Key | Result |
|---|---|---|
| Hidden | CENTER | TogglePlay, go to Bar |
| Hidden | LEFT / RIGHT | Bar + Scrub |
| Hidden | UP / DOWN | Bar |
| Hidden | BACK | not consumed |
| Bar | LEFT / RIGHT | Scrub |
| Bar | CENTER | CommitScrub if scrubbing, otherwise TogglePlay |
| Bar | UP | Button(lastButton), default SUBTITLES |
| Bar | DOWN | nothing (reserved for tabs) |
| Bar | BACK | CancelScrub if scrubbing, otherwise Hidden |
| Button | LEFT / RIGHT | previous / next button, no wrap |
| Button | CENTER | Menu(b, checked index) |
| Button | DOWN | Bar |
| Button | BACK | Hidden |
| Menu | UP / DOWN | move, clamped |
| Menu | CENTER | Select, back to Button(b) |
| Menu | BACK | Button(b) |
| Menu | LEFT / RIGHT | consumed, nothing |
| Menu (SUBTITLES, Delay row) | CENTER | SubtitleDelay (adjust mode), no Select |
| SubtitleDelay | LEFT / RIGHT | AdjustSubtitleDelay(-1 / +1, repeat), stays |
| SubtitleDelay | UP / DOWN | consumed, stays |
| SubtitleDelay | CENTER / BACK | Menu(SUBTITLES, delayRow) + CommitSubtitleDelay |
| SubtitleDelay | FAST_FORWARD / REWIND | CommitSubtitleDelay, then Bar + Scrub |
| any | — | with an error, only BACK, not consumed |

Strings (`player_` keys):

| Key | Value |
|---|---|
| `player_menu_speed` | Speed |
| `player_menu_subtitles` | Subtitles |
| `player_menu_audio` | Audio |
| `player_menu_zoom` | Aspect ratio |
| `player_sub_off` | None |
| `player_track_forced` | %1$s (forced) |
| `player_track_unknown` | Track %1$d |
| `player_lang_unknown` | Unknown language |
| `player_zoom_fit` | Fit |
| `player_zoom_fill` | Fill |
| `player_zoom_stretch` | Stretch |
| `player_speed_unavailable` | Speed not available with this audio |
| `player_error_title` | Unable to play the video |
| `player_error_hint` | Press Back to return |

Done when: the logic is fully tested on the JVM and the overlay compiles. It is not wired in yet.

### Wave 2 — I. Integration (one agent)

**Owns:** `SRC/ui/FilmApp.kt`, `SRC/ui/player/PlayerScreen.kt` (and `SRC/MainActivity.kt` only if strictly needed).

**First:** re-read `PlayerScreen.kt`, since the buffering reviewer may have changed it. Do not touch:
- the LoadControl constants,
- `PlaybackLog`,
- the progress, `startPositionMs` and track-restore/save listener logic.

**`PlayerScreen` changes:**
- Inflate `R.layout.player_surface`; set `isFocusable = false` and `descendantFocusability = FOCUS_BLOCK_DESCENDANTS`. Remove `requestFocus()`, `setControllerVisibilityListener` and `BackHandler(enabled = controlsVisible)`.
- Add `ui = rememberPlayerUiState(player)` and `PlayerOverlay(...)`. `onZoom` sets `playerView?.resizeMode`.
- Media keys: play/pause/play/pause as today. FF/RW → `ui.onMediaKey`. `playerView?.showController()` → `ui.show()`.
- Commit the seek with `player.seekTo`, plus `Log.i(TAG, "seek commit …")`.
- Subtitle padding follows `ui.visible`.
- The existing error and audio state is passed into the overlay; the old `Text` is removed.
- Signature gains `info: PlaybackInfo? = null`; when null, use `PlaybackInfo.file(name)`.

**`FilmApp` changes:**
- `Screen.Playback` gets `info`; `play()` gets `info`.
- Movie detail → `PlaybackInfo.movie(model.item)`.
- Show detail → `PlaybackInfo.episode(model.item, ep)`.
- `resume()` → build it from `movieDetail` / `showDetail`.
- Browser → null.

**Done when:** all tests are green; `assembleDebug` and `assembleProfile` succeed; Back closes a menu, then hides the controls, then exits.

**Then:** Opus review, then the device test. The coordinator updates `PLAN.md` and `docs/`.

---

## (D) Tests

All on the JVM; the current 432 must stay green.

- **BackdropPicker:**
  - null / "" / "xx" language accepted; "en" rejected
  - aspect ratio outside range and width < 1280 rejected
  - primary wins when eligible
  - otherwise vote → count → width
  - empty → null
- **TmdbHttpApi / Refresh:**
  - fixture produces `textlessBackdropPath` and schema 3
  - schema-2 item → one `movie(id)`, no search
  - schema 3 → zero calls
- **LibraryCompat:** a JSON without the new field reads as null.
- **CatalogMapper:**
  - `wideArtUrl` is w780 of the textless backdrop
  - `logoSmallUrl` is w300
  - `backdropUrl` prefers the textless one
  - stills use original
- **TmdbImages:** the new tiers.
- **PlaybackInfo:**
  - movie
  - episode with title, and without title (code used)
  - file name without extension
- **CatalogView:**
  - `resolve` for every combination of stored value and legacy boolean
  - `next()` cycle
- **WideLayout:**
  - eligibility needs both art and logo
  - collections and unmatched become posters
  - order preserved within each section
  - header only when both sections are non-empty
  - `firstRowCount` = min(4, wide), or min(7, posters) when there are no wide tiles
  - `indexOf` accounts for the header
  - spans 7 / 4 / 28
- **PlayerTime:**
  - 0 → "0:00"; 59,999 → "0:59"; 3,599,000 → "59:59"; 3,600,000 → "1:00:00"; 3,949,000 → "1:05:49"
  - remaining uses U+2212
  - unknown or negative duration → null
- **SeekAccumulator:**
  - first press steps
  - repeats 1–2 skipped, 3 accepted
  - burst multipliers
  - clamped to 0 and to duration − 1 s
  - `commit` returns the target and clears it; `cancel` clears
- **PlayerInput:** every row of the reducer table, plus error mode and the menu clamps.
- **TrackLabels:** "ita"; "und"; null language; two Italian tracks that differ only by codec or channels; forced subtitles; label passthrough.
- **TrackMenus params** (built with `Format.Builder` and `TrackGroup`):
  - "None" gives params that `chosenText` reads as off
  - a chosen track is read back by `chosenText` / `chosenAudio`
  - `changedTrackTypes` reports only the type touched
  - `textOffChecked`
- **SpeedMenu:** English labels; `indexOf(1f) == 3`.

---

## (E) Device checklist (profile build)

Before every key press, confirm the focused window is `it.homecinema.tv`.

1. **Display:**
   - `adb shell dumpsys display | grep -iE "mActiveModeId|mDefaultModeId|DisplayModeRecord|mOverrideDisplayInfo"`, plus `wm size` and `wm density`.
   - Confirm the active mode is 3840×2160 and note its refresh rate. If it is 1080p, decision B2 flips.
2. **First launch log:** about 63 detail requests and 0 searches; `wide eligible n/m` for both sections. Second launch: 0 requests.
3. **4K video:** during the "Back to the Future" 4K DTS playback:
   - `adb shell dumpsys SurfaceFlinger` shows the SurfaceView buffer at 3840×2160, composited by the hardware overlay (not GPU/"Client"), with the overlay hidden, visible, and with a menu animating.
   - `FilmPerf dropped=` stays the same as with the overlay hidden.
4. **Screenshots** (`adb exec-out screencap -p`):
   - Top bar over a bright Home backdrop and over the black catalog, compared with `appletv-barra-menu.jpg`. Selected tab solid Light; outline while the bar has focus.
   - Wide grid compared with `appletv-righe-orizzontali.jpg`: logo inside the tile, no title below, "Other titles" section.
   - Player with the subtitle menu (`appletv-player-sottotitoli.jpg`) and the speed menu (`appletv-player-velocita.jpg`). **Screencap can show the video as black**: photograph the TV, or compare the overlay only.
5. **Player behaviour:**
   - Centre toggles pause and the bar stays while paused.
   - Hold Right for 3 s: the label moves and **exactly one** `smb open` appears after release.
   - FF/RW media keys; Back goes menu → controls → exit.
   - Auto-hide after 5 s; subtitles move above the bar.
   - Subtitle and audio choices still log `tracks chosen`, and are restored with `tracks restored` on resume. "None" is saved as `textOff`.
   - Speed with an AC3 file (passthrough) and a DTS file (FFmpeg): either it applies, or the notice appears.
   - Aspect ratio menu.
   - Player opened from the Browser shows the file name.
   - An episode shows "Show · S1 E3" plus the episode title, with the logo top-left.
6. **Frame timing:**
   - `adb shell dumpsys gfxinfo it.homecinema.tv reset`, then 20× DPAD_RIGHT + 10× DPAD_DOWN, then `dumpsys gfxinfo it.homecinema.tv | grep -E "50th|90th|95th"`.
   - Run it for the poster grid, the wide grid, the Home rows and the open player overlay.
   - Target p90 < 25 ms (today p50 19 / p90 24).
7. **Memory:**
   - `adb shell dumpsys meminfo it.homecinema.tv | grep -E "TOTAL PSS|Graphics|Native Heap"` after 2 min each: Home, wide grid scrolled to the end, 4K playback with the overlay.
   - Growth must stay ≤ about 20 MB over 128 MB. If it is over, revert stills, then logos, to w300 / w500 via the constants.
8. **Legibility at 3 m:**
   - 13 sp grey text (years, cast characters) has no truncation.
   - Detail logos are sharp.
   - Tile logos are readable.
9. **TMDb key in logs:** count must be 0.

---

## (F) Open questions for the user (at the demo)

1. **Titles without 16:9 art in the "Tiles" view.** The default (A) puts them in a separate "Other titles" section with posters, which breaks A–Z order. Alternatives:
   - (B) a dark 16:9 tile with only the title in text, keeping A–Z;
   - (C) the uncropped poster at the left of a 16:9 tile, with the title beside it.

   B and C bend the "only with backdrop and logo" rule, so they need the user's OK.
2. **Selected tab while focus is in the content:** solid light pill (default, as requested), or a faint glass pill so that only the focused card is bright?
3. **Player tabs "Info" / "Episodes":** do them in F6 together with "next episode"?
4. **Frame-rate matching:** try switching to 50 Hz for 25 fps content (series)? 24p isn't offered by this TV/stick.
5. **Home and detail backdrops at full 1080p** (TMDb `original`, about +14 MB): worth an A/B test?
6. **Using the textless backdrop for Home and detail too:** is that OK? It avoids the title appearing twice under the logo.

### Critical Files for Implementation
- app/src/main/java/it/homecinema/tv/ui/player/PlayerScreen.kt
- app/src/main/java/it/homecinema/tv/ui/library/CatalogPane.kt
- app/src/main/java/it/homecinema/tv/library/tmdb/TmdbHttpApi.kt
- app/src/main/java/it/homecinema/tv/ui/components/TopBar.kt
- app/src/main/java/it/homecinema/tv/ui/FilmApp.kt

---

# Follow-up: 16:9 tiles in the Home rows (Opus, 3 Dec 2026)

User request after trying it on the stick: the tile style works very well on the Movies screen, but it should be used on Home too.

## Plan: 16:9 tiles on the Home rows

### Decisions
1. **Fallback: option (b).** "Movies" shows only the eligible titles, as 16:9 tiles. The others go in a separate row right after it, "Other movies", as vertical posters. "TV Shows" / "Other shows" and "Favorites" / "Other favorites" work the same way.
   - This is the Home version of the grid's approved fallback A ("Other titles"), which is the only option that respects both user rules.
   - (a) would add 242 dp posters to a short 16:9 row. The row height would go back up, and the row would look mixed.
   - (c) goes against the user's "horizontal on Home too".
   - *(Superseded on 11 Dec 2026: a single row per kind, no "Other" rows; see the follow-up at the end.)*
   - **Same rule as the grid header:**
     - The "Other …" row appears only when both parts are non-empty.
     - With **no** eligible titles, the main row ("Movies") stays as posters under its own title and key `mov`. No "Other" row.
     - With all titles eligible, there is no "Other" row.
2. **Split after `take(HOME_ROW_LIMIT)`.**
   - Split the same 20 recent titles (favorites: the same list as today), keeping their order within each part.
   - Home shows exactly the same titles, only reorganized. No extra image loads. `CatalogMapper.home` is unchanged.
3. **Eligibility is one shared function.**
   - New `WideLayouts.isWideEligible(item: CatalogItem): Boolean`: `wideArtUrl` and `logoSmallUrl` both non-null and non-blank.
   - `WideLayouts.eligible(e)` calls it.
   - ~~Posters are never cropped: an ineligible item is always drawn with `HomePoster`.~~ Superseded on 11 Dec 2026: an ineligible item gets a cropped poster or a text tile in the same `WideArtCard`.
4. **Size: reuse `WideArtCard` as it is, at 198×111.**
   - No API change. It uses the same `wideArt` request at 396×222 and the same `logoSmall` at 240×84 as the grid, so Home and the Movies/TV Shows grid share the Coil memory cache.
   - 208×117 (the Continue size) would need a size parameter plus a 416×234 decode, and the cache would no longer be shared.
   - The 5% width difference from Continue goes on the device checklist; it is not a blocker.
5. **Home is always 16:9.** It does not follow the per-section LIST/GRID/WIDE preference, which belongs to `CatalogPane`; a LIST view makes no sense on a Home row.
   - A single constant reverts it: `HomeLogic.WIDE_ROWS = true`.
   - With `false` the layout is exactly today's: one poster row per kind, no "Other" rows.

### File changes
**`ui/library/WideLayout.kt`**
- Add `fun isWideEligible(item: CatalogItem): Boolean` to `WideLayouts`.
- Rewrite `eligible(e)` to use it. Behaviour is unchanged.

**`res/values/strings_home.xml`**
- Add:
  - `home_row_movies_other` = "Other movies"
  - `home_row_shows_other` = "Other shows"
  - `home_row_favorites_other` = "Other favorites"

**`ui/home/HomeRows.kt`, pure logic (the only place the split happens)**
- `enum class HomeRowStyle { CONTINUE, WIDE, POSTER }`.
- `HomeRowKind` gets new entries with distinct ids, because the id is both the `LazyColumn` key and the `cardKey` prefix. Order:
  - `CONTINUE("cont")`
  - `MOVIES("mov")`, `MOVIES_OTHER("mov2", home_row_movies_other)`
  - `SHOWS("show")`, `SHOWS_OTHER("show2", …)`
  - `FAVORITES("fav")`, `FAVORITES_OTHER("fav2", …)`
- `HomeLogic`:
  - `const val WIDE_ROWS = true`.
  - `data class HomeRow(val kind: HomeRowKind, val style: HomeRowStyle, val items: List<CatalogItem>)`. For CONTINUE, `items` stays empty and the continue list comes from the model.
  - `fun layout(model: HomeModel, wide: Boolean = WIDE_ROWS): List<HomeRow>`, for each of the movies, shows and favorites lists:
    - Partition with `isWideEligible`.
    - If `wide` is true and the eligible part is non-empty: emit `HomeRow(MAIN, WIDE, eligible)`, then, if the rest is non-empty, `HomeRow(OTHER, POSTER, rest)`.
    - Otherwise: `HomeRow(MAIN, POSTER, all)`.
    - Empty lists produce no row. CONTINUE comes first if the model has continue items.
  - `rows(model)` becomes `layout(model).map { it.kind }`, so existing callers keep working.
  - `cardKeys` and `locate` work on `layout(model)`. They must use the same `layout` and `items` as rendering, in the same order. No re-partitioning anywhere else.

**`ui/home/HomeRows.kt`, UI**
- `HomeRows(...)` takes `rows: List<HomeRow>` instead of `List<HomeRowKind>`.
- `LazyColumn`:
  - key `row.kind.id`, `contentType = row.style`, so slots are reused by style.
  - `contentPadding(bottom = 93.dp)`. That is 250 − 157, so a WIDE last row can still be scrolled to the top by `scrollRowToTop` (today's 27 dp would stop it about 66 dp short, with the row above cut off).
- Row title: `stringResource(row.kind.title)` as today.
- `LazyRow`: keep the 20 dp spacing, start/end 48 dp and top 4 dp. Add `bottom = 14.dp` to `contentPadding` only when `style == WIDE`, as a gap for the scaled tile.
- Items (`itemsIndexed(row.items, key = { _, item -> item.key }, contentType = { _, _ -> row.style })`):
  - **WIDE:**
    - Read `val art = item.wideArtUrl; val logo = item.logoSmallUrl`.
    - If both are non-null (they always are, given the split): `WideArtCard(title = item.title, imageUrl = art, logoUrl = logo, onClick = { onOpen(item) }, onFocused = { onCardFocused(key, item) }, modifier = Modifier.cardFocus(position, key))`.
    - Otherwise use the defensive fallback `HomePoster`.
  - **POSTER:** `HomePoster`, unchanged (112×168 plus title and year).
  - **CONTINUE:** unchanged.
  - `cardFocus` (up to the tab, `entryFocus`, `restoreFocus`) and `onCardFocused`, which drives the hero follow, carry over unchanged. `WideArtCard`'s modifier is already on the focusable node.
- Optional: log `wide eligible n/m home` once per model change, like `CatalogPane` does.

**`ui/home/HomeScreen.kt`**
- `val rows = remember(model) { HomeLogic.layout(model) }`.
- `hasRows = rows.isNotEmpty()`.
- Pass `rows` to `HomeRows`.
- `HomeLogic.locate(model, restoreKey)` stays (it calls `layout` internally).
- The hero, the spacers (25 / 184 / 10) and the 250 dp height are unchanged.

### Height budget (dp)
- The column stays 540: 27 + 44 + 25 + 184 + 10 + 250. The hero is unchanged.

| Row | Height |
|---|---|
| WIDE row | title 28 + top padding 4 + tile 111 + bottom gap 14 = **157** |
| Poster row | about 242 (unchanged) |
| Continue row | about 175 (unchanged) |

- **Scale overflow:** 1.08 × 111 adds about 4.4 dp on each side. That fits in the 4 dp top padding plus `LazyRow`'s cross-axis clip tolerance (the 168 dp posters already rely on this), and in the 14 dp bottom gap.
- **With a WIDE row focused (snapped to the top):** 157 of the 250 dp are that row. The remaining 93 dp show the next row's title (28) and about 61 dp (55%) of its tiles or posters. This is the Apple TV peek; today the 242 dp poster row shows almost nothing of the next row.
- **Columns per screen:** (960 − 48) / (198 + 20) ≈ 4.2, so about 5 tiles are composed per row, against about 7 posters. The cost per item is similar: 2 images plus a scrim, against 1 image plus 2 texts.

### Known trade-offs to state to the user
- Strict "most recent first" order is broken within a section: eligible titles come first, as in the grid.
- If a title changes rows while the user is in a detail page (for example its logo arrives), its key changes from `mov2/x` to `mov/x`. `locate` then returns null and focus falls back to the first card. This is acceptable.

### Tests
**`HomeLogicTest`**
- Fixture: `item(...).copy(wideArtUrl = "a", logoSmallUrl = "l")`.
- Update `emptyRowsHidden`: replace `HomeRowKind.entries.toList()` with the explicit list `[CONTINUE, MOVIES, SHOWS, FAVORITES]`. The fixtures have no art, so no "Other" rows appear.
- The existing `locate` and `cardKey` tests stay valid (same indices).
- Add:
  - Mixed: MOVIES is WIDE with the eligible titles in input order, and MOVIES_OTHER is POSTER with the rest, right after it. Same for SHOWS and FAVORITES.
  - All eligible: no `*_OTHER` row.
  - None eligible: MOVIES is POSTER with all titles; no `*_OTHER` row.
  - Only art, only logo, or blank strings: not eligible.
  - `layout(model, wide = false)` gives exactly today's rows, all POSTER.
  - `locate` finds a card in MOVIES_OTHER (for example `"mov2/m:2"` resolves to row 2, column 0 when Continue is present), and `cardKeys` matches the order of `layout().items`.
  - `cardKey(MOVIES, k) != cardKey(MOVIES_OTHER, k)`.

**`WideLayoutTest`**
- Add a case for `isWideEligible`, and check that `of()` behaves as before.

Run `./gradlew testDebugUnitTest` and the lint/build.

### Device checks (Fire TV, ARM32)
1. Home screenshot:
   - "Movies" and "TV Shows" are 16:9 tiles with the logo inside and no text below.
   - "Other movies" posters appear only if there are ineligible titles.
   - No tile is a cropped poster.
2. Focus:
   - Entry focus lands on the first card.
   - Up from the first row goes to the tab.
   - Back from a detail page restores the same tile.
   - Back from the rows goes to the tab and scrolls the rows to the top.
3. Hero follows the focus after the existing delay, on both a tile and a poster.
4. Moving down through every row:
   - Each row snaps to the top in 250 ms.
   - The last WIDE row also reaches the top.
   - The scaled tile isn't clipped at the top or bottom, and doesn't cover the next row's title.
5. Frame times for quick left/right and up/down scrolling over 20 tiles: p90 < 25 ms (gfxinfo/framestats). PSS no worse than before (`dumpsys meminfo`).
6. Compare Home with the Movies "Tiles" view: same tile look. Check whether the 198 vs 208 dp width difference from Continue is noticeable.

### Critical Files for Implementation
- app/src/main/java/it/homecinema/tv/ui/home/HomeRows.kt
- app/src/main/java/it/homecinema/tv/ui/home/HomeScreen.kt
- app/src/main/java/it/homecinema/tv/ui/library/WideLayout.kt
- app/src/main/java/it/homecinema/tv/ui/components/WideArtCard.kt (reused unchanged)
- app/src/test/java/it/homecinema/tv/ui/home/HomeLogicTest.kt
- app/src/main/res/values/strings_home.xml

---

# Follow-up: a single list of tiles, faint pill, nearly square logos (Opus plan, Sonnet code, 11 Dec 2026)

User decisions after trying it on the stick: "put everything together and crop the poster"; "faint pill, same style on every screen with the pill"; "allow nearly square logos: yes".

## 1. Uniform tiles, no "Other"
- Tiles view (Movies and TV Shows) and the Home rows: **a single list** of identical 16:9 tiles (198×111 dp), 4 per row, in the same order as the entries (A–Z; on Home, most recent first). The "Other titles" header, the "Other movies / Other shows / Other favorites" rows and their strings are gone.
- Tile content (`WideLayouts.artOf`, a pure function shared by the grid and Home):
  - textless backdrop **and** logo -> `WideArt.Backdrop`, as before;
  - otherwise, if there is a poster -> `WideArt.Poster`: the `w500` poster cropped with `ContentScale.Crop` and `Alignment.TopCenter` (the top 37% stays: only one edge is cut, and titles printed halfway down or at the bottom fall outside), with the bottom scrim and the title at bottom-left;
  - otherwise -> `WideArt.Text`: only the title on `Raised`.
- Collections are always `Poster` (the collection's poster or a member's) or `Text`, and keep the count badge at bottom-right.
- Image: `w500`, requested at 396×222 with `Scale.FILL` (decodes to about 396×594, 0.94 MB); the crop happens at draw time. This is a declared exception to the "tile × 2" rule in §1 (see the table row). The Tiles view no longer shares the grid's `w342` cache.
- A title keeps the same cell (single `contentType`) when its art changes, and so does focus.
- To check on the stick: the top of "Back to the Future" (title cut off at the bottom?), the doubled title when the poster has a full one below ours, memory and frames on Home (p90 < 25 ms).

## 2. Faint pill for the selected item, the same everywhere
- New colour `SelectedFaint` (`Light` at 22%, `0x38F5F5F7`), text `Light`. With focus it stays `Light` with `Dark` text.
- Where: tab bar (`TopBar`), season tabs, view toggle, A–Z index, the player button with its menu open. Nothing else has a pill-style "selected" state.
- tv-material 1.1.0: the pill colour animates (spring), the text does not. To avoid a flash of text in the wrong colour, in `TopBar` the pill sits inside `key(doesTabRowHaveFocus)`: it is recreated when the row's focus changes, so colour and text switch together. Movement between tabs is still animated. Recheck if tv-material is updated.
- This choice **reverses** the earlier request for a solid light pill even when focus is elsewhere.

## 3. Nearly square logos
- `LogoPicker`: minimum aspect-ratio threshold lowered from 1.0 to **0.90** (0.988 passes, 0.8 and 0.89 do not), with two groups: wide logos first (>= 1.0), then nearly square ones; within each group language (it, en, none), vote, vote count, width. Every logo chosen so far stays the same; only titles that have none today change. Intended consequence: a wide English logo beats a square Italian one.
- `MetaSchema.CURRENT = 4`: on first launch with the share reachable, every already-matched title makes one detail call again (about 63–70 requests, a few seconds, once). Posters, plots and textless backdrops are refreshed too.
- The logo boxes do not change (`Fit`): a 0.988 logo in the 16:9 tile measures about 42×42 dp. Fallback ready if it turns out unreadable: in `WideArtCard` read the logo's `intrinsicSize` and, if width/height < 1.5, use a 56×56 dp box.

# Follow-up: Info / Episodes tabs and Next episode in the player (Opus plan, Sonnet code, 11 Dec 2026)

## 1. Tabbed panel
- Pressing Down on the bar (with no seek pending) opens the panel: focus goes to the first tab. Tabs: movie = `Info`; episodes of a known series = `Info`, `Episodes`; file from the Browser = none (Down does nothing). The tab row sits below the times (26 dp pills, y 500–526): focused tab = `Light` pill with `Dark` text; selected tab when focus is further down = `SelectedFaint` with `Light` text; other tabs are text only at 60%.
- Panel open: the whole block (title, buttons, bar, times, tabs) moves up by 230 dp (`PANEL_SHIFT`), an extra scrim darkens the background, and the panel occupies y 304–540 with no glass. Subtitles are hidden (alpha 0) while it is open. The panel does not hide by itself (`PlayerFocus.autoHides()`).
- `Info`: plot (and for movies the line with year, duration, genres, rating) on the left; on the right Video ("4K · HDR10", from the tracks), Audio and Subtitles in use. The title is not repeated: it is already in the controls.
- `Episodes`: season rows (only if there is more than one, same pill) and non-focusable 208×117 tiles (same images as the show detail screen, check mark, progress); the episode being played carries "Now playing".
- Keys: Left/Right between tabs, seasons and episodes; Down from `Episodes` to the episode being played; Up from the episodes to the seasons (or to the tab); OK on another episode starts it, on the current episode closes the panel; Back from the panel returns to the bar.
- Changing episode = a new `Playback` screen replacing the old one (`replaceTop` in `FilmApp`), hence a new player: Back from the new episode returns to the show detail screen; zoom and speed go back to Fit and 1×; audio and subtitles are reapplied (choice is per series). `setMediaItem`/`prepare` are in the player's effect (not in `remember`) so that the old player releases the decoder and the SMB file before the new one opens them.

## 2. Next episode
- `NextEpisode.after`: the next one in the same season, otherwise the first one of the following season that has episodes; missing episodes or seasons are skipped (E4 -> E6); from Specials you do not move to the seasons and vice versa; last episode: nothing.
- Card at bottom-right (still, "Next episode", "S1 E4 · Title", "In N s", "Play" pill) when fewer than 40 s remain (a tenth of the duration for short files: `NextUpRules`), only with controls hidden. OK = immediately; Back = removes the card and stops the automatic switch (it reappears when seeking back in the file). At the end of the file, with no card dismissed and no panel open, it switches by itself; otherwise the controls reappear.
- The finished episode is marked as watched (last progress at the end of the file) even when switching with OK at more than 10% from the end. From the Episodes tab the real position is saved.
- Log (tag `FilmPerf`): `panel open tab=…` / `panel close`, `nextup armed left=Ns next=S1E4`, `nextup dismissed`, `next episode auto|button S1E3->S1E4`, `episode switch tab S1E3->S2E1`, `progress finished S1E3`, `player release pos=…` (must precede the new `play start`).
- Show detail screen: `selectedSeason` is also remembered for `startEpisodeKey`, so after switching to another season the screen reopens on the right season.
- To try on the stick: log order when changing episode, black screen/HDMI reconnection when going from HDR to HDR, `dropped=` with the panel open in 4K.

## 3. Skip intro / Skip recap pill
- White pill ("Skip intro" / "Skip recap") at bottom-right, same position as the Next-up card, with the controls hidden only. Virtual focus like Next-up: OK seeks to the end of the range, Back dismisses it for that range only (consumed, the video does not close), arrows show the controls as usual.
- Visible for the first 10 s of the range (until 1 s before its end if sooner; `SkipRules`). Leaving the range and coming back (seek back, resume inside it) re-arms it; a dismissal also lasts only until the position leaves the range. No auto-skip.
- Precedence: pending seek > Next episode card > skip pill. Never shown with an error, with the controls/panel open or while scrubbing.
- Ranges: MKV chapters read over SMB plus TheIntroDB (episodes only, switchable in Settings > External databases > TheIntroDB), merged by `SkipRanges.merge`; each source is loaded after the first READY and publishes on its own as soon as it answers (the ranges are re-merged after each one, so a fast online answer never waits for the SMB read); only the online lookup has a 5 s limit, a late chapter read is still merged while the player is open. Log (tag `FilmPerf`): `skip ranges count=N`, `skip shown intro|recap`, `skip intro|recap ->end`, `skip dismissed`.

## Settings screens
- Top level: *Network*, *External databases*, *Language*, *Subtitles* (value = current preset name or Custom), *Launch animation* (On/Off, OK toggles in place). Back from each returns to the previous screen of the stack.
- *External databases* (same row style as Settings): *TMDb* (value = key status; opens the TMDb key screen, whose Back returns here) and *TheIntroDB* (value On/Off).
- *TheIntroDB*: one toggle row "Skip intro and recap" (On/Off, focused first; turning it off clears the cached answers), then the privacy note and a short description of the service, both in small text at 60% opacity, 16 dp horizontal padding.
- After a language change the activity is recreated and the app reopens on the top-level Settings.
- *Subtitles*: five rows (Style, Size, Text color, Background, Text edge) in a 420 dp column on the left, a live preview card on the right (see "Subtitle options (Dec 2026)"). OK on a row moves to the next value, wrapping around, and saves at once.
- The Settings rows scroll under the title. The last one, *About Kinora*, shows the installed version, or "X available" when a newer one exists; the side menu's *About* entry opens the same screen and then carries an 8 dp dot.
- *About* (no scrolling): the mark (80 dp), name and version; rows *Check for updates* (value = state; OK checks, or opens *Update available*), *Check automatically* (On/Off), *Credits and licences*, *Privacy*; at the bottom the licence and the repository address as plain text.
- *Update available*: on the left installed and new version, the two ways to install and two notes; on the right the QR code on a white 224 dp card with the address. Nothing takes focus. No download, no pop-up.
- *Credits and licences*: TMDB logo and notice, one row per component (value = licence), then the non-affiliation sentence. The list scrolls to its ends when the first or last row is focused. OK opens the licence text.
- *Licence text* and *Privacy*: plain text in one focused container; Up/Down scroll by 80% of its height.

## Show detail screen: top-right buttons and pages
- **Page A**: logo, data row, overview, season tabs and episode row. **Page B** (down from the episodes, a slide of a literal 224 dp) is **the cast only**.
- **Top-right button group**: three `RoundIconButton`s of 36 dp (`ChromeHeight`), 12 dp apart, at top 27 dp / end `SAFE_H`. Left to right: *bookmark* (`ic_bookmark`, `ic_bookmark_fill` when favorite; label "Add to / Remove from Favorites"), *check* (`ic_check`, `ic_check_circle_fill` when every episode is watched, chosen by `DetailLogic.showWatchedIcon`; label "Mark as watched / unwatched", `detail_show_watched_label` / `detail_show_unwatched_label`) and *"..."* (opens the show options panel, which keeps its own "Mark show as watched" item). Each shows its label on focus (`FocusLabelHost`).
- **Focus graph**: bookmark, check and "..." — Left/Right move along the group, ends and Up are `Cancel`. `topDown` (Down from all three) = the selected season tab if there is a season, else the cast, else `Cancel`. Season tabs: Up = bookmark. Episodes: Up = season tab, Down = cast (or `Cancel` with no cast). Cast: Up = episode row (bookmark if the show has no season). With no episodes the screen opens on the bookmark (`InitialFocus(..., reset = true)`).
- The page-B "Favorites" and "Mark show as watched" pills (and the `detail_favorites` string) are gone. The movie screen keeps its layout, but it now hosts a `FocusLabelHost` and its round icon buttons (favorite, watched, restart, versions, "...") show focus labels below them.

## Focus labels
- `FocusLabelHost` (screen root) provides `LocalFocusLabels` and draws a single label layer as its last child, so no parent clips it (no Popup/Dialog). `Modifier.focusLabel(text, placement, focused)` registers a button.
- Placement: `Below` (default: detail screens, top bar menu and view toggle) or `Above` (player controls). The chip is centred on the button and kept inside a 48 dp safe margin; text longer than the safe band is ellipsized on one line.
- Timing: the label appears only after 450 ms of steady focus on the same button (`LABEL_DELAY_MS`), fades in over 150 ms and out over 100 ms. Moving focus between adjacent buttons fades the old label out and shows the new one only after the delay.
- Look: `PopupGlass` chip with a `GlassStroke` border, 8 dp corners, 12 sp `labelMedium` text, padding 10×4.
- Buttons with labels: round icon buttons on the movie and show detail screens (via `RoundIconButton.labelPlacement`), the top bar menu button, the view toggle and the player controls.

## Follow-up: Next episode in Continue watching
- Same single row, same title; one tile per show and per movie, sorted by event time (latest of progress `updatedMs` and watched `atMs`) then key, at most 20. The row is hidden when it has no tiles.
- Per show (`UpNext.pick`, pure, over the local episodes in order, specials last):
  - Progress newer than (or without) any watched episode: resume tile as before.
  - A regular episode (season >= 1) watched more recently: suggest the first unwatched episode after it by position (gaps and missing seasons are skipped, rolls over to the next season, never goes into Specials). If that episode already has progress it is a resume tile (bar, no label) placed by the watched time.
  - No such episode (finale watched, or show marked watched): the show is excluded, even with older progress.
  - Ties on the time (bulk marking): the episode furthest along. Watching a special neither creates nor changes a suggestion; special progress still gives a resume tile.
- Next tile: still (or show backdrop), no progress bar, text "Next episode · S1 E5" (`home_next_episode`, en/it/es/de/fr; not in `FormatStrings`). OK plays the episode from the start; MENU opens the detail page. No overlay or extra line.
- The show detail start episode uses the same `UpNext.pick`, then the first episode of the lowest regular season, then the first special. The player's `NextEpisode.after` is unchanged.

## Network: sign-in and folder explorer
Three screens (mockups in `docs/reference/mockups/net-1..5-*.png`). Rows are `MenuRow`s spanning the full content width like the other settings screens; secondary text is `bodySmall`, Light at 60%; focus scale 1.05.

**1. Overview (`NetworkScreen`).** "Add manually" opens a `TextEntryDialog` "PC (IP or name)". A discovered PC or a manual address opens the sign-in. The saved-folder tile shows the live scan status (same texts as the library status line). The saved-folder detail has Open, Change folder (opens the sign-in for the saved PC: user and domain prefilled, the saved password is reused when PC, user and domain match), Test connection, Remove.

**2. Sign-in (`NetworkLoginScreen`).** Title = PC name (reverse DNS, else the address), subtitle = address. Rows: Username, Password (masked; "Saved" when reusable), Domain (optional, "—"), *Sign in as guest* checkbox; then a primary `PillButton` "Connect" and ONE status line under it ("Connecting…" or the error from `smbErrorMessage(e, guest, CONNECT)`). It never asks for a share or a folder. Guest on hides Username, Password and Domain; focus stays on the checkbox. One logon attempt per press, no retries. Values live in `LoginFields` held by FilmApp (plain memory, never saved state); coming back from the explorer keeps them and focuses Connect. Empty fields: `error_missing` (validation by `LoginValidation`).
- Checkbox row (`CheckboxRow`): a `MenuRow` whose trailing element is a 22 dp rounded square (6 dp corners). Off: 2 dp stroke at 40% of the row's content color, empty. On: filled with the content color and a dark `ic_check` (colors invert on the focused light row). OK toggles it. Semantics: `Role.Checkbox` and `toggleableState`.

**3. Explorer (`NetworkExplorerScreen`).** One screen with an internal location stack (`ExplorerNav`). Level 0 = the PC's disk shares (title = PC name, subtitle "Shared folders · N", rows with the small `ic_network` icon and the share remark as trailing text). If listing the shares fails or is empty: `error_shares`, a "Try again" row and an "Enter share name" row (a share name, not a path). Level 1+ = folders (rows with `ic_folder`), title = folder name, under it the breadcrumb (start-ellipsized) and "12 folders · 3 videos" (two plurals: `explorer_folders`, `explorer_videos`); empty: `explorer_empty`; more than 1000: footer `explorer_capped`.
- Top button (levels 1+; its slot stays reserved while a level loads, the button appears when the listing is shown): `ChromePillButton`, 36 dp (`ChromeHeight`), `BarGlass` fill with a 1 dp `GlassStroke` at rest, `Light` fill and `Dark` text with scale 1.05 when focused, 18 dp `ic_check`, `labelLarge`, `ChromeTabPadding` horizontal padding. Text "Use as library folder"; when the location is already the saved source it reads "Current library folder" and OK does nothing. If a different folder is saved, OK opens a centered card (520 dp, `PopupGlass`, 18 dp corners, `GlassStroke`) "Replace the library folder?" with Replace (primary, focused) and Cancel; the first save asks nothing, and the same folder with a different login is saved without asking (it only changes the credentials and rescans). If saving fails, the explorer stays open with `error_save`.
- Focus: OK on a row enters it. Up from the first row reaches the top button. After a listing appears the first row is focused (the top button if there are no subfolders, "Try again" on an error); coming back with Back focuses the folder we came from (scroll to it, then request focus). Back goes up one level; at the share list it leaves the explorer for the sign-in. Back while loading cancels.
- Errors and timing: listings are cached per location for the life of the screen; results of stale requests are discarded (request id); 15 s timeout gives `error_slow` and a "Try again" row; a folder without permission shows `error_denied_folder` inline and is not fatal; "Loading…" while waiting.
- Saving: the folder is saved with the credentials used to sign in, the shared SMB session is reset, a rescan starts if the source changed (or the last scan failed), and the overview comes back with focus on the saved-folder tile.

## Launch animation (Dec 2026)
A logo animation of about 4.1 s (at most 5 s from its first frame, plus about 0.7 s of app launch), not skippable, drawn as an overlay above the app on a cold start. It starts from ONE focused tile (ring and progress bar, no wordmark); the strip scrolls three positions (the strip moves left under the fixed centre ring, new tiles enter from the right, like a tvOS carousel) and ends in the full logo, then the wordmark appears. Code: `ui/launch/` (`LaunchIntro.kt` pure timeline, `LaunchIntroGate.kt` key gate, `LaunchOverlay.kt` drawing); tokens `LaunchTileWidth` (72 dp) and `LaunchWordmarkSize` (44 dp, converted to sp) in `Dimens.kt`. It is not a screen: no `Screen.Splash`, Home composes underneath from the start of the hold (see Performance) and the overlay (`Box` above `FilmApp`) is removed when done.

**Lockup** = mark (Canvas, mirrors `mark()` in `docs/icon/generate_icon.py` and `ic_launcher_foreground.xml`) + wordmark `R.string.app_name` in ONE `Text` (Inter SemiBold from the theme typography). Background `Color.Black`. Not `banner.png` (gray background).

| Element (tile width w = 72 dp, h = w*9/16) | Value |
|---|---|
| Canvas | 1.9w x 0.8w |
| Strip | 5 tiles, pitch 1.12w (gap 0.12w), corners 0.14w; tile i at offset d = i - scroll pitches from the centre; tiles with abs(d) > 1.5 are not drawn |
| Tile look by offset | fill Light with alpha lerp(0.27, 1, 1-abs(d)) for abs(d) < 1, else 0.27; progress bar (track #C4C4C7, Dark fill 38% of the track, inset 0.09w, height 0.07h) with alpha max(0, 1-abs(d)) |
| Tile 0 / others | tile 0 uses tileAlpha and tileScale (0.92 -> 1, about its own centre); the others use neighbourAlpha |
| Focus ring | fixed at the centre, offset 0.07w, stroke 2 dp, Light 75%; only alpha and scale (1.04 -> 1) animate |
| Fade / clip | one screen-space mask: the Canvas is an `Offscreen` layer; after the tiles, bars and ring a `drawRect` with a horizontal gradient (0 at the edges, 1 from s to 1-s, s = (0.95w - 0.62w) / 1.9w) and `BlendMode.DstIn`. Every tile goes through it; the end frame equals the icon |
| Lockup centring | `lockupShift` 1 -> 0 as `translationX` on the Row's graphicsLayer = shift * (row width - mark width) / 2: the lone tile starts centred on screen, the whole lockup ends centred (no layout animation) |
| Mark to wordmark gap | 14 dp |
| Wordmark | Inter SemiBold 44, letterSpacing -0.5 sp, Light, centred vertically on the tile |

| Time (ms) | What | Easing |
|---|---|---|
| 0 | opaque black | |
| 0-400 | tile 0 and bar alpha 0 -> 1, scale 0.92 -> 1 | emphasized (0.2, 0, 0, 1) |
| 150-400 | ring alpha 0 -> 1, scale 1.04 -> 1 | FastOutSlowIn |
| 400-550 | pause | |
| 550-1100 | step 1: scroll 0 -> 1 (neighbour alpha 0 -> 1 over 550-950, FastOutSlowIn) | emphasized |
| 1100-1250 | settle (scroll exactly 1) | |
| 1250-1800 | step 2: scroll 1 -> 2 | emphasized |
| 1800-1950 | settle | |
| 1950-2550 | step 3: scroll 2 -> 3 | emphasized |
| 2550-3050 | wordmark alpha 0 -> 1, lockupShift 1 -> 0 | LinearOutSlowIn / emphasized |
| 3050-3700 | hold | |
| 3700-4100 | overlay alpha 1 -> 0, lockup scale 1 -> 1.03 | FastOutSlowIn |
| 4100 | overlay removed | |

**Rules**
- Not skippable: `MainActivity.dispatchKeyEvent` calls `LaunchIntroGate.onKey` before `PlayerKeyRouter`; while the overlay is active every key-down except the volume keys (VOLUME_UP/DOWN/MUTE always pass) is consumed with no effect. The matching key-up and held-key repeats are consumed even after the overlay is gone (Back acts on key-up and would exit the app from Home).
- Reduced motion: no overlay when `ValueAnimator.areAnimatorsEnabled()` is false.
- Cold start only: `shouldPlay(enabled, firstInProcess, restored, animationsEnabled)`, decided synchronously in `onCreate` before `setContent`; `LaunchIntroGate.shownThisProcess` is set at once. It does not replay on a language recreate, a return from the player, a Home-button relaunch or a back-exit relaunch while the process lives.
- Setting: Settings > Launch animation (OK toggles, On/Off), `UiPrefs` file `ui_prefs`, key `launch_animation`, default on.
- API 31+: `res/values-v31/themes.xml` makes the system splash black with an invisible icon (`splash_blank`), so there is no double logo before the animation.
- Performance: one `withFrameMillis` loop writes the elapsed time into a `mutableLongStateOf`, read only in `drawBehind` / `graphicsLayer` lambdas (no recomposition per frame). The full-screen overlay `Box` has its own `graphicsLayer` (`ModulateAlpha`, per-frame alpha) over an opaque black `background`, so frames do not invalidate the root layer shared with `FilmApp`; the lockup has a small `graphicsLayer` and the mark Canvas a small `Offscreen` layer. No blur, no layout animation. Per-frame clock step clamped to 50 ms before `HOLD_START` (a stall freezes the animation instead of skipping it) and to 1000 ms from `HOLD_START` on (a stall in the static hold counts as real time, so the total stays about 4.1 s); hard cap 5000 ms of real time from the first frame; wall time advances by the raw frame delta clamped to 1000 ms (returning from the background does not hit the cap at once); if the clock is still before 3700 ms at 4700 ms of wall time a forced 300 ms fade starts, timed on wall time. The overlay also has an enabled empty `BackHandler`.
- Home is not composed until the clock reaches `HOME_READY` (= `HOLD_START`, 3050 ms: the wordmark slide is over and the screen is static), a forced exit starts, or the overlay is done (`isHomeReady`): the stick cannot animate and load Home at once, so the load jank lands in the static hold. Without the intro Home composes immediately. Until then the black window background shows under the opaque overlay; keys are consumed by the gate anyway.
- Decorative: no semantics, not focusable.

## Follow-up: Subtitle options (Dec 2026)

Reference mockups: `docs/reference/mockups/sub-1-settings.png` (Settings screen) and `sub-4-styles.png` (the four presets).

**Presets** (Style row cycles Default -> Large text -> Classic -> Outline -> Default and overwrites all four fields; a style matching no preset reads "Custom", derived with `SubtitleStyles.resolve`, never stored; OK on Custom goes to Default):

| Preset | Size | Colour | Background | Edge |
|---|---|---|---|---|
| Default | Medium | White | None | Drop shadow |
| Large text | Large | White | None | Drop shadow |
| Classic | Medium | White | Solid | None |
| Outline | Medium | White | None | Outline |

**Values** (font Inter SemiBold, window transparent, edge colour black, all fixed)
- Size, as a fraction of the view height: Small 0.045, Medium 0.0533, Large 0.065, Extra large 0.080.
- Colour: White `#FFFFFF`, Yellow `#FFD60A`.
- Background: None (transparent), Translucent (`#99000000`), Solid (`#000000`).
- Edge: None, Drop shadow, Outline.
- Embedded styling (ASS colours, SRT italics) is kept; embedded font sizes are ignored so the user's size wins.

**Settings > Subtitles screen** (D-pad)
- Entry: focus on the first row (Style). Up/Down move between rows, OK = next value of the row (wraps), saved at once with `SubtitlePrefs.save`. Back returns to Settings.
- Layout: `ScreenScaffold` "Subtitles"; left column 420 dp wide with the five rows; 22 dp gap; right a 432 x 243 dp preview card (18 dp corners, 1 dp `GlassStroke` border, vertical gradient `#6F8FB5` to `#1E1A16`) with a real Media3 `SubtitleView` showing a 2-line sample cue, styled by the same `applyKinoraStyle` as the player; below it a footnote (bodySmall, Light 60%).

**Player delay adjust mode**
- Left/Right: -/+ 0.1 s; held, the step becomes 0.5 s after 10 repeats; the value stops once at 0 (the repeat continues past it only after a new press); range +/-10 s.
- OK or Back: done. Up/Down are consumed. FF/RW commit the value and then seek.
- Delay pill: 320 dp pill at the top centre (title, -/value/+, explanation, hint); subtitles are not lifted while adjusting.
- Renderer: `OffsetTextRenderer` wraps the text renderer; positive = later (the position handed to the subtitle decoder is `positionUs - delay`), with an `isEnded` override: the override stops the stream from holding ENDED back (the wrapper hides the inner TextRenderer from Media3's final-stream-end hook).

**Persistence**: the delay is stored per movie and per series in `TrackChoice.textDelayMs` (0 = in sync); the look is global, in `SubtitlePrefs` (file `subtitle_prefs`, enum names as strings).

**Known limits**: image subtitles (PGS) keep their own look; seeks with a positive delay can lose lines in the first seconds; changing the delay live may hide the line currently shown.
