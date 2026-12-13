# Plan F4 + F5: Home, catalog, movie and show detail pages, favorites and watched

Designed by Opus on 1 Dec 2026 from 6 reference photos supplied by the user (Cinaura and NOVA); to be handed to Sonnet agents. Same format as `docs/LIBRARY_PLAN.md`. Common rules: UI in Italian at the time of this plan; no commits; never log the TMDb key, host, user or full paths; paths are relative to `app/src/main/java/it/homecinema/tv/`, tests in `app/src/test/java/it/homecinema/tv/`.
Reference photos (kept locally in `docs/reference/`, not in the repository; open with Read): `361bdba1` show detail; `6653fd8b` movie cast; `5dc41f80` movie detail; `2df83920` NOVA grid; `9a1d0f04` NOVA list with A–Z index; `505ade1b` NOVA home. In this document "photo 1…6" means this order (1 show detail, 2 movie cast, 3 movie detail, 4 NOVA grid, 5 NOVA list, 6 NOVA home).

## 0. Adaptation decisions
| Topic | Decision | Reason |
|---|---|---|
| Logo on Home (PLAN §5 open item) | **Title logo** from TMDb; if missing, title in Inter Bold. Close PLAN §5 | the photos show it |
| Titles under posters | **Grid without titles**; title and year of the selected item in the header next to the counter; Home rows have the title (1 line) and the year below | fits 7 columns; the spec asked for titles → confirm with the user at the first demo (option in Settings in F7) |
| Colors | current gray/black theme; primary button is a light pill `#F5F5F7` with dark text; light progress bars; gray star | Apple TV style, no one else's branding |
| Movie actions | single row [▶ Play] (favorite) (watched) (versions, only if more than one file); only "…" at the top right | three actions together as in the spec, fewer focus jumps |
| TV shows | page 1: logo, data, overview, season tabs, episode row; page 2 (below): actions (Favorites, Mark show as watched) and cast; "…" at the top right | "episodes first, then the same things as the movie" |
| Episode detail | no extra screen: with focus on an episode the overview area shows that episode's title and overview (150 ms fade); OK plays/resumes; MENU or long press opens the episode panel (Play from beginning, Mark as watched/unwatched) | |
| Seasons | only those with local files; season 0 at the end as "Specials" | |
| Collections | a group only with ≥ 2 local movies with the same `belongs_to_collection.id`; tile with the collection poster and a numeric badge; OK opens a sub-grid by year; in the list "3 movies"; on Home movies stay single | |
| "Cinaura dimensions" | not copied | feature specific to that app |
| PC name in the source line | not shown (only technical badges, languages, number of versions) | privacy |
| Burger menu | left side panel over Home: Profile ("Profile 1"), Refresh library, Network, Settings, About (TMDb and Inter credits, in F7) | |
| Alphabetical order | `TitleFold` without the leading article: il, lo, la, i, gli, le, l', un, uno, una, un', the, an. "A" is NOT removed. The article is removed only if followed by a space and ≥ 1 letter ("I, Robot" stays under I) | |

## 1. Design specification
Base: 1920×1080 at 320 dpi = **960×540 dp**; safe margins 48 dp at the sides, 27 at top/bottom (usable area 864×486 dp).

**Typography** (Theme.kt, Inter): `displaySmall` 36 sp Bold (−0.5) title without logo; `headlineMedium` 26 Bold; `titleLarge` 20 SemiBold row titles; `titleMedium` 17 Medium list rows; `bodyLarge` 16 Regular line height 22 overviews; `bodyMedium` 14; `titleSmall` 14 Medium; `labelLarge` 14 SemiBold tabs/buttons; `labelMedium` 12 SemiBold badges/A–Z index; `bodySmall` 12 character/year. No text < 12 sp.
**New colors:** `Scrim = Black`; `Glass = Color(0x99_2C2C2E)` unselected round buttons; `Track = Color(0x4DFFFFFF)` bar track.
**Focus:** tile scales 1.08 + `Light` border 2 dp (tv-material Card/Border); buttons/tabs/index entries: from `Glass` to `Light` background with `Dark` text, scale 1.05. Animations only via `graphicsLayer` 150–250 ms; no animated shadows or blurs.
**Backdrops (modest CPU, API 28, no RenderEffect):**
- `BackdropLayer`: `w1280` image with Coil `size(1280,720)`, Crop, Coil crossfade disabled; two gradient scrims with `drawBehind`: horizontal black 0.85 on the left → transparent at 65% of the width; vertical transparent up to 45% of the height → black 1.0 at the bottom.
- `SoftBackdrop` (list, pages without a sharp backdrop): `w300` decoded at 160×90 px, a single stack blur of radius 8 in our own Coil `Transformation` (~14 thousand pixels, < 5 ms, then cached), scaled up with `FilterQuality.Low` + 0.55 black scrim.
- Backdrop change: preload with `imageLoader.execute` and switch only after success (no black flash); `Crossfade(tween(800))` on two layers.

### 1.1 Home (photo 6)
1. Top bar y 27, h 36 dp (inside a 44 dp band): round 36 dp burger on the left; pill tabs HOME/MOVIES/TV SHOWS in the center (selected `Raised`, focused `Light`); on the right a status pill (`labelLarge`, 36 dp tall) (only during scan/matching/network or TMDb problems), replacing `LibraryStatusLine` at full width.
2. Hero area (HOME section only) y 96–280: logo in a box max 380×120 dp at the bottom left; below it, at 12 dp, a data line `bodyMedium` ("2025 · Thriller · 1 h 34 min" / "3 seasons"); it never takes focus.
3. Rows: `LazyColumn` 250 dp high at the bottom (y 290–540). A row = 236 dp: title `titleLarge` (28 dp), **112×168 dp** poster, title on 1 line with ellipsis, year `bodySmall`. One full row + the header of the next is visible. Row change: `animateScrollToItem` 250 ms; backdrop stays still. Spacing 20 dp (~6.5 tiles).
Rows (empty ones hidden): **Continue watching** (16:9 tiles 208×117 dp, still or `w780` backdrop, 4 dp bar, below "S1 E3 · Title" or the movie title; after a finished episode, a "Next episode · S1 E4" tile without a bar, see UI_DESIGN "Follow-up: Next episode in Continue watching"); **Movies** (20 most recent); **TV Shows** (20 most recent); **Favorites** (movies+shows by date added).
**Rotating backdrop:** pool ≤ 10 items with a backdrop (first those with a logo: 5 recent, then favorites, then random; daily seed); 9 s per image, 800 ms fade; the next backdrop+logo is preloaded 2 s before; with focus in the rows the backdrop follows the tile after 400 ms of steady focus (400 ms fade); returning to the bar resumes the rotation; paused if the screen is not RESUMED, the menu is open or the section ≠ HOME; the first backdrop has no fade.
**Focus:** entry = first tile of the first row; return from a detail page = the tile that opened it (§4); up from the first row = selected tab; up/down between rows = the card in that row whose horizontal centre is closest to the current card's on-screen centre, using each row's own scroll (Apple TV style). A card directly above or below wins; off-screen cards are ignored unless none are visible; ties go to the left card. Vertical moves do not re-scroll the destination row unless the card is clipped. Left/Right unchanged; Back from the rows = tab and scroll to the top; Back on the tab: if section ≠ HOME → HOME, otherwise closes the app; Play/Pause on a Continue watching tile resumes immediately (OK does the same, MENU opens the detail page). The tab changes section on focus but the content follows after 150 ms.

### 1.2 Movies/TV Shows grid (photo 4)
- Header y 80, h 32: on the left the counter `labelLarge` ("41 movies and 1 collection", "22 shows"), "·", the selected item's title and year in `onSurfaceVariant`; on the right a pill toggle with 2 icons (list, grid) 36 dp.
- `LazyVerticalGrid` **7 columns**, tile **106×159 dp**, spacing 20 horizontal/24 vertical, `contentPadding` 48 at the sides and 16 top/bottom, stable keys + `contentType` (single/collection).
- Collection badge: bottom right 6 dp from the edge, pill h 22 dp, black 70%, `ic_stack` icon 14 dp + number `labelMedium`.
- Focus: from the tab down = first tile (`focusProperties { down = firstCard }`); up from the first row = tab, from the last 2 columns = toggle; from the toggle up = tab, down = last column; MENU key switches view; Back = tab + scroll to the top. View saved per section (`ViewPrefs`, DataStore).

### 1.3 List view (photo 5)
- `SoftBackdrop` of the selected item (updated after 250 ms of steady focus).
- Large poster at x 48, y 88, **280×420 dp**, `w500`, 16 dp corners, changes after 120 ms (200 ms fade).
- Central list x 360–820, `LazyColumn` with 44 dp rows: title `titleMedium` 1 line; on the right, in a column, year or "3 movies"/"3 seasons" `bodyMedium` `onSurfaceVariant`; focused row: `Light` pill at 12% with white text, no scale.
- A–Z index: 32 dp column at x 880, present letters (+ "#" for digits) `labelMedium` 18 dp high; absent letters not shown.
- Focus: entry = first item (or last visit); right = current letter in the index; up/down in the index: `scrollToItem` to the first item of the letter, no animation; left/OK from the index = item; up from the first row = tab; the toggle sits above the index.

### 1.4 Movie detail (photos 3 and 2)
Fixed `BackdropLayer`; two "pages" with `translationY` animated over 250 ms.
- **Page A:** round 36 dp "…" on the right (y 27, x 868); logo in a 420×140 box at y 40; 20 dp below, the data line: rating badge (rectangle, 4 dp corners, 1 dp border, 12 sp text), "★ 6.4", year, "1 h 34 min", ≤ 3 genres separated by " · "; overview `bodyLarge` ≤ 4 lines, 560 dp wide; source line `labelMedium` ("4K", "HDR10"/"DV", "DTS 5.1" badges; audio icon "ITA, ENG"; subtitles icon "ITA"; "2 versions" if more than one file); actions at y ~400: primary pill h 40 with 22 inner margin ("▶ Play" / "▶ Resume" + "42 min left"), 40 dp round buttons: favorite (empty/filled bookmark), watched (circle with check), "restart" only with progress, versions only if more than one file.
- **Page B** (−300 dp): the logo stays, other data at alpha 0; "Cast" `titleLarge`; `LazyRow` of 96 dp circles (`w185`), name `titleSmall` 1 line 120 wide, character `bodySmall` gray, spacing 24, ≤ 15.
- Focus: entry Play; right/left along the actions; up from an action = "…"; down = cast (page B); up from the cast = actions; the circles take focus but OK does nothing; Back closes the page and focus returns to the originating tile.
- "…" panel (`SidePanel` on the right, 360 dp): file info (name, size, badges); Mark as unwatched (if watched); Remove progress; Fix match: disabled "coming soon" (F3).
- Edge cases: without metadata → `Dark` background with gradient, text title, no cast, actions present; key no longer in the library → "Content no longer available" and Back.

### 1.5 Show detail (photo 1)
- Page A: logo 380×110 at y 32; data line: rating, "N seasons" (local), genres; overview 3 lines (with focus on the episodes it becomes "S1 E3 · Title" + the episode overview); **season tabs** y ~300: pills h 36 with 16 inner margin, spacing 8, selected `Raised`, focused `Light`+`Dark` text, label "Season N" or "Specials", the season changes on focus; **episode row** y ~350: 16:9 tiles **208×117 dp** (still `w300`), spacing 20; below "S01 E05" `labelLarge` + title `bodySmall` 1 line + " · Watched"; 4 dp bar (full and light if watched) + 22 dp round check at the top right; missing still = darkened show backdrop with "E5" in the center.
- Page B: actions (Favorites, Mark show as watched/unwatched), then cast as in the movie.
- Focus: entry = **starting episode** in its season (`UpNext.pick` (resume the newest progress, or the first unwatched after the most recently watched regular episode); otherwise the first of the lowest season >= 1; otherwise the first special); up from the episodes = current season tab (`focusRestorer`); down from the tabs = starting episode if in that season, otherwise the first; down from the episodes = page B; up from the tabs = "…"; OK on an episode plays/resumes; MENU/long press = episode panel.

## 2. Missing data
**Models: only fields with a default value.** `Library.version` does NOT change and `JsonLibraryStore` is not touched (a field without a default would make the file unreadable → `.bad` → library lost).
```kotlin
object MetaSchema { const val CURRENT = 2 }   // 1 = F2 metadata
// MovieMeta, additions:
val logoPath: String? = null, val certification: String? = null,
val collection: CollectionRef? = null, val metaSchema: Int = 1
@Serializable data class CollectionRef(val id: Int, val name: String,
    val posterPath: String? = null, val backdropPath: String? = null)
// ShowMeta, additions:
val logoPath: String? = null, val certification: String? = null,
val voteAverage: Double? = null, val numberOfSeasons: Int? = null, val metaSchema: Int = 1
// EpisodeMeta, additions:
val runtimeMin: Int? = null
```
**TMDb** (language shown as it-IT, the default; it is now the chosen metadata language, with `include_image_language` adapted to it): movie `/3/movie/{id}?language=it-IT&append_to_response=credits,translations,images,release_dates&include_image_language=it,en,null` (`belongs_to_collection` is already in the detail); TV show `append_to_response=credits,translations,images,content_ratings,` + seasons (first call 16 seasons: `MAX_APPENDS - fixed.size`); DTOs: `number_of_seasons`, `vote_average`. `include_image_language` is required.
**Logo choice (`LogoPicker`, pure):** only `.png` (no `.svg`); language it, then en, then none (others excluded → fall back to text); on ties: `vote_average`, `vote_count`, width; discard aspect ratio < 1.0; URL `w500`. Dark logos: `TitleLogo` computes once the mean luminance of the opaque pixels (800×280 bitmap, `Transformation`); < 0.25 → white tint.
**Rating (`Certifications`):** movies from `release_dates`: Italy non-empty (first type 3 theatrical, then any), then United States, then null; shows from `content_ratings`: Italy, then United States. Shown as is.
**Metadata already stored:** in `MetadataEnricher`, `MATCHED`/`LOW_CONFIDENCE` items with `meta.metaSchema < CURRENT` request ONLY the detail with `meta.tmdbId` (no search, state unchanged; error → keep the old ones, no `ERROR`). Note: `seedKnown()` puts the old ones in `knownMovies`: the update path must ignore them if the schema is old. ~63 requests, once only. The same path closes the known F2 limitation: shows with local seasons but no episode meta and `now - fetchedMs > 7 days` → redo the detail. Without a key, nothing.
**Technical file info:** now from the name (`TechTags.fromFileName`, reuses `ReleaseTags`, computed on the fly, not stored): resolution 2160p/UHD/4K→"4K", 1080p, 720p; HDR: DV/DoVi→"DV", HDR10+→"HDR10+", HDR; audio TrueHD/Atmos, DTS-HD MA, DTS, DDP/EAC3→"DD+", AC3/DD5.1→"DD", AAC; channels 5.1/7.1; languages ITA→IT, ENG→EN, JAP/JPN→JA, KOR, GER, SPA; SUBITA/SUB-ITA→IT subtitles. In F6 the player records the real tracks (`MediaFacts`), which take precedence. Reading the header with Media3 is **not recommended now** (`Format.colorInfo` is null in 1.9.0; `moov` at the end of MP4s; ~1 minute over 63 files competing with the player): reconsider in F7 on demand when the page opens, with a cache.
**Collections:** from `MovieMeta.collection`, grouping computed in the UI (`CollectionGrouper`).

## 3. Favorites, watched, progress
Separate store: `filesDir/user/state-<profileId>.json` (atomic, like the library); profile `"default"`. The library is cleared on `sourceId` change/"Remove folder": **"Remove" does not touch this file**.
```kotlin
// user/model/UserState.kt (T0)
@Serializable enum class UserMediaType { MOVIE, SHOW, EPISODE }
@Serializable data class UserState(val version: Int = 1, val profileId: String = "default",
    val favorites: Map<String, Favorite> = emptyMap(),      // key = item key (movie or show)
    val watched: Map<String, Watched> = emptyMap(),         // key = mediaKey
    val progress: Map<String, Progress> = emptyMap())       // key = mediaKey
@Serializable data class Favorite(val type: UserMediaType, val tmdbId: Int? = null, val atMs: Long)
@Serializable data class Watched(val type: UserMediaType, val tmdbId: Int? = null, val season: Int? = null,
    val episode: Int? = null, val atMs: Long)               // tmdbId: of the movie or of the show
@Serializable data class Progress(val type: UserMediaType, val itemKey: String, val tmdbId: Int? = null,
    val season: Int? = null, val episode: Int? = null, val positionMs: Long, val durationMs: Long, val updatedMs: Long)
data class MediaRef(val mediaKey: String, val itemKey: String, val type: UserMediaType,
    val tmdbId: Int? = null, val season: Int? = null, val episode: Int? = null)
object MediaKeys {
    fun movie(itemKey: String): String = itemKey
    /** "e:<showKey>#<s>:<e>"; episode without a number: "e:<showKey>#<s>:f<first 8 hex digits of the SHA-1 of the lowercase path>" */
    fun episode(showKey: String, season: Int, episode: Int?, filePath: String): String
}
```
Lookup first by `mediaKey`, falling back to `(type, tmdbId[, season, episode])` through `UserStateIndex` (covers `mergeMovies` and renamed files).
**Rules (`WatchRules`, pure):** progress saved only from ≥ 2 min; > 90% = watched and the progress is removed; duration ≤ 0 = progress without a percentage; manual "Mark as watched" = watched + removes progress; "Unwatched" removes the mark; show watched = all local episodes watched ("Mark show as watched" for all of them); Continue watching: one tile per show (resume the most recent episode, or the next unwatched one after the latest finished episode, `UpNext.pick`) and per movie, by event time descending, ≤ 20; the player's own next-episode button is in F6.
```kotlin
interface UserStateStore { suspend fun load(): UserState?; suspend fun save(state: UserState) }
class JsonUserStateStore(file: File) : UserStateStore
interface PlaybackStateStore {                       // used by the player
    fun progressOf(mediaKey: String): Progress?
    fun reportPosition(ref: MediaRef, positionMs: Long, durationMs: Long)   // applies WatchRules
    fun clearProgress(mediaKey: String)
}
class UserStateRepository(private val store: UserStateStore, private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis) : PlaybackStateStore {
    val state: StateFlow<UserState>
    fun start()                                        // loads; unreadable file -> .bad and empty state
    fun toggleFavorite(ref: MediaRef)                  // ref.type MOVIE or SHOW
    fun setWatched(refs: List<MediaRef>, watched: Boolean)
    suspend fun flush()                                // from MainActivity.onStop
}
object UserGraph { fun repository(context: Context): UserStateRepository }
object WatchRules {
    const val MIN_PROGRESS_MS = 120_000L; const val WATCHED_RATIO = 0.90
    sealed interface Outcome { data object Ignore : Outcome; data object Watched : Outcome; data class Keep(val positionMs: Long) : Outcome }
    fun onPosition(positionMs: Long, durationMs: Long): Outcome
    fun fraction(p: Progress): Float?          // null if the duration is unknown
}
class UserStateIndex(state: UserState) {
    fun progress(ref: MediaRef): Progress?; fun isWatched(ref: MediaRef): Boolean; fun isFavorite(ref: MediaRef): Boolean
}
```
Writes are batched with a 500 ms wait; state is published immediately. Now: `PlayerScreen` with `startPositionMs: Long = 0L` and `onProgress: ((Long, Long) -> Unit)? = null` (every 15 s while playing, on pause, `onStop`, close): this way Continue watching and resume already work; if it causes problems it can slip to F6. F6: Resume/Start over prompt, tracks, `MediaFacts`, next episode.

## 4. Architecture and navigation
No ViewModel or Hilt. `FilmApp` holds `LibraryRepository` and `UserStateRepository` (`collectAsState`); screen models are pure functions in `remember(lib, user)` (`CatalogMapper.home/movieDetail/showDetail`).
New `Screen`s: `MovieDetail(key)`, `ShowDetail(key)`, `CollectionGrid(collectionId)`, `Playback(entry, ref: MediaRef? = null, startMs: Long = 0L)` (replaces the current one); `Screen.Menu` removed (the menu is a panel on Home); `Video`/`SpeedTest` stay for the folder browser.
**State on return (critical):** today `when (stack.last())` removes `HomeScreen` from the composition and its `rememberSaveable` values are lost. Fix: `rememberSaveableStateHolder()` + `holder.SaveableStateProvider(key = screenKeyOf(screen))` around every screen ("home", "movie:<key>"…); `holder.removeState(key)` when it leaves the stack. On Home, section, view, `LazyGridState`/`LazyListState` and `lastFocusedKey` stay saved; every tile registers its key with `onFocusChanged`, the one with `key == lastFocusedKey` receives a `FocusRequester` and on re-entry `InitialFocus(restoreRequester)` gives it focus. "Done" criterion: Back from a detail page returns to the same tile, same section and view.
The backdrop rotator lives in `HomeHeroState` (`rememberHeroState(pool)`), only the index is saved; `LocalLifecycleOwner` stops it.
**Coil (1.5 GB shared RAM):** explicit sizes: grid poster `w342` 212×318; rows `w342` 224×336; large poster `w500` 560×840; backdrop `w1280` 1280×720; wide tile `w780` 416×234; still `w300`; cast `w185`; logo `w500` 800×280. Hardware bitmaps on; memory cache 15% (measure `getprop dalvik.vm.heapgrowthlimit`: if ≥ 256 MB go to 20%); disk 250 MB; preload only the next backdrop.
**Grids:** `items(key, contentType)`, immutable models computed once per library, no costly `remember` in tiles, 150 ms crossfade only on posters, no `Modifier.shadow`; beyond a few thousand items sort `SortKey` off the main thread.
**"profile" build:** `buildType` `initWith(release)`, debug signing, `isDebuggable = false`, R8 on; same signature → installs over the debug build without losing data. Smoothness measurements only on this build.

## 5. Tasks
| Shared files | Owner |
|---|---|
| `libs.versions.toml`, the two `build.gradle.kts` (profile buildType; no new dependencies), `library/model/*`, `user/model/*`, `ui/theme/Theme.kt`, `res/drawable/ic_*.xml` (Material Symbols Rounded, Apache 2.0), `NOTICE` | T0 |
| `library/tmdb/{TmdbDto,TmdbHttpApi,TmdbImages,LogoPicker,Certifications}.kt` + tests | T1 |
| `library/tmdb/MetadataEnricher.kt` + tests | T2 |
| `user/*` (excluding `model`) | T3 |
| `ui/catalog/*`, `library/parse/TechTags.kt`, `ui/library/PosterItem.kt` | T4 |
| `ui/components/*` (also `TopBar.kt`, `PosterCard.kt`) | T5 |
| `ui/home/*`, `ui/library/LibraryStatusLine.kt` | T6 |
| `ui/library/{LibraryGrid,LibraryList,AlphaIndexBar,CollectionGridScreen,CatalogPane,ViewPrefs}.kt` | T7 |
| `ui/detail/*` | T8 |
| `ui/FilmApp.kt`, `MainActivity.kt`, `ui/MainMenuScreen.kt` (to be deleted), `ui/player/PlayerScreen.kt` | T9 |
| `PLAN.md`, `README.md`, `docs/*` | T10 (coordinator) |
Strings: each task uses `res/values/strings_<task>.xml` (with `<plurals>`), `strings.xml` is not touched. Dependencies: ask the coordinator.
**Waves:** 0 = T0; 1 = T1, T2, T3, T4, T5 in parallel; 2 = T6, T7, T8 in parallel (against the T4 and T5 interfaces); 3 = T9; 4 = T10 + test on the stick.
Tests: `JAVA_HOME="$(/usr/libexec/java_home -v 17)" ./gradlew testDebugUnitTest`; the **255 existing tests stay green** (T1 updates the assertions that pin `append_to_response`).

### T0. Models, theme, icons
Fields from §2, `user/model/UserState.kt` from §3, styles/colors from §1 in `Theme.kt`, icons (play, restart, bookmark, bookmark_fill, check_circle, check_circle_fill, more_horiz, list, grid, stack, star, audio, subtitles, person, settings, network, refresh, info), profile buildType. Test `LibraryCompatTest`: the hand-written resource `test/resources/library/library_f2.json` in F2 format without the new fields reads with the new classes (`metaSchema == 1`, `logoPath == null`); a full round trip of a `MovieMeta` with all new fields is identical. Done when `assembleDebug assembleProfile testDebugUnitTest` are green.

### T1. TMDb: logo, rating, collection
```kotlin
internal class ImageDto(@SerialName("file_path") val filePath: String? = null,
    @SerialName("iso_639_1") val language: String? = null, @SerialName("vote_average") val voteAverage: Double = 0.0,
    @SerialName("vote_count") val voteCount: Int = 0, val width: Int = 0, @SerialName("aspect_ratio") val aspectRatio: Double = 0.0)
internal class ImagesDto(val logos: List<ImageDto> = emptyList())
internal class CollectionDto(val id: Int, val name: String? = null,
    @SerialName("poster_path") val posterPath: String? = null, @SerialName("backdrop_path") val backdropPath: String? = null)
// + MovieDto.images, .releaseDates (results[iso_3166_1, release_dates[certification,type]]), .belongsToCollection
// + ShowDto.images, .contentRatings (results[iso_3166_1, rating]), .numberOfSeasons, .voteAverage; EpisodeDto.runtime
data class LogoCandidate(val path: String, val language: String?, val voteAverage: Double, val voteCount: Int, val width: Int, val aspectRatio: Double)
object LogoPicker { fun pick(logos: List<LogoCandidate>): String? }
object Certifications {
    fun movie(byCountry: Map<String, List<Pair<String, Int>>>): String?      // country -> (certification, type)
    fun show(byCountry: Map<String, String>): String?
}
object TmdbImages { /* + */ fun logo(path: String?): String?; fun posterLarge(path: String?): String?; fun backdropMedium(path: String?): String?; fun backdropSmall(path: String?): String? } // w500, w500, w780, w300
```
`movie()`/`show()` fill the new fields with `metaSchema = MetaSchema.CURRENT`; first show call `MAX_APPENDS - 4` seasons. Tests: update `TmdbHttpApiTest` (lines ~99, 121, 172, 180–182; 16 seasons in the first call and then the remaining ones); resources `movie_detail_full.json`, `tv_detail_full.json`; `LogoPickerTest` (.svg discarded, it > en > none, vote, `fr` excluded, empty → null); `CertificationsTest` (Italy before US, empty string ignored, type 3 preferred); the "key does not leak" test stays.

### T2. Updating already stored metadata
The "detail only" path from §2 in `MetadataEnricher` (old schema; shows with local seasons without episode meta, at most every 7 days); no search; `match` unchanged; error → old meta; `api == null` no calls; respects parallelism, progress, `onUpdate`, stop after 401. Tests with a fake `TmdbApi`: schema 1 → a single `movie(id)` and no search; schema 2 → zero calls; error → old meta intact and state unchanged; show with a new season → `show(id, localSeasons)` and meta with a recent `fetchedMs` not requested; without a key no calls; `knownMovies` does not reuse the old ones.

### T3. User state
Files `user/{UserStateStore,JsonUserStateStore,UserStateRepository,UserStateIndex,WatchRules,UserGraph}.kt` (pure `MediaKeys` implementation in `user/model`). Interfaces in §3. Tests: rules at the boundaries (119 s, 120 s, 89.9%, 90%, duration 0); fallback on `tmdbId` after a key change; episode key without a number; save/reload, corrupt file → `.bad` and empty state; favorites survive the library's `clear()`; batched writes (`runTest`, virtual time); `setWatched` on a list removes the progress entries.

### T4. Catalog logic (pure)
```kotlin
enum class MediaType { MOVIE, SHOW }
data class CatalogItem(val key: String, val type: MediaType, val title: String, val sortKey: String, val year: Int?,
    val posterUrl: String?, val posterLargeUrl: String?, val backdropUrl: String?, val backdropSmallUrl: String?,
    val logoUrl: String?, val genres: List<String>, val runtimeMin: Int?, val seasonCount: Int?,
    val collection: CollectionRef?, val tmdbId: Int?, val addedMs: Long, val unmatched: Boolean)
sealed interface GridEntry { val key: String; val sortKey: String; val title: String
    data class Single(val item: CatalogItem) : GridEntry
    data class Collection(val ref: CollectionRef, val posterUrl: String?, val members: List<CatalogItem>) : GridEntry } // key "c:<id>"
object SortKey { fun of(title: String): String }                     // TitleFold without the leading article (§0)
data class IndexEntry(val letter: Char, val firstIndex: Int)
object AlphaIndex { fun letterOf(sortKey: String): Char; fun build(entries: List<GridEntry>): List<IndexEntry> } // '#' for digits
object CollectionGrouper { fun group(items: List<CatalogItem>): List<GridEntry> }   // at least 2 members; members by year
data class ContinueItem(val ref: MediaRef, val itemKey: String, val title: String, val subtitle: String?, val imageUrl: String?, val fraction: Float?)
data class HomeModel(val continueWatching: List<ContinueItem>, val movies: List<CatalogItem>, val shows: List<CatalogItem>,
    val favorites: List<CatalogItem>, val heroPool: List<CatalogItem>)
data class CastUi(val name: String, val character: String?, val photoUrl: String?)
data class MovieDetailModel(val item: CatalogItem, val overview: String?, val certification: String?, val rating: Double?,
    val tech: TechInfo, val files: List<FileRef>, val cast: List<CastUi>, val ref: MediaRef,
    val isFavorite: Boolean, val isWatched: Boolean, val progress: Progress?)
data class EpisodeUi(val ref: MediaRef, val season: Int, val episode: Int?, val code: String, val title: String?,
    val overview: String?, val stillUrl: String?, val file: FileRef, val fraction: Float?, val watched: Boolean)
data class SeasonUi(val number: Int, val name: String?, val episodes: List<EpisodeUi>)   // 0 at the end
data class ShowDetailModel(val item: CatalogItem, val overview: String?, val certification: String?, val seasons: List<SeasonUi>,
    val startSeason: Int, val startEpisodeKey: String?, val cast: List<CastUi>, val ref: MediaRef, val isFavorite: Boolean, val allWatched: Boolean)
object CatalogMapper {
    fun movies(lib: Library?): List<CatalogItem>; fun shows(lib: Library?): List<CatalogItem>     // ordered by sortKey
    fun home(lib: Library?, user: UserState, nowMs: Long): HomeModel
    fun movieDetail(lib: Library?, key: String, user: UserState): MovieDetailModel?
    fun showDetail(lib: Library?, key: String, user: UserState): ShowDetailModel?
}
data class TechInfo(val resolution: String?, val hdr: String?, val audio: String?, val channels: String?,
    val audioLangs: List<String>, val subLangs: List<String>)
object TechTags { fun fromFileName(name: String): TechInfo }
object Formats { fun runtime(min: Int): String /* "1 h 34 min", "48 min" */; fun rating(v: Double): String /* "6.4" */; fun code(s: Int, e: Int?): String /* "S01 E05" */ }
```
`PosterItem`/`PosterMapper` stay until T9 removes them (`@Deprecated`). Tests: `SortKeyTest` ("Le città di pianura"→"citta di pianura", "A Complete Unknown" under A, "I, Robot", "The Batman", "L'amica geniale", "It"); `AlphaIndexTest`; `CollectionGrouperTest` (1 member does not group, 3 do, order by year, group sorted by the collection name); `TechTagsTest` (real names from F2 §3.3); `CatalogMapperTest` (only local seasons with 0 at the end; starting episode; one tile per show; Favorites by date; `heroPool` only with a backdrop and those with a logo first); `FormatsTest`.
Note: in the Formats example the rating decimal separator shown to the user depends on the UI locale (Italian at the time of this plan used a comma, e.g. "6,4").

### T5. Components
```kotlin
@Composable fun BackdropLayer(url: String?, modifier: Modifier = Modifier, scrim: ScrimStyle = ScrimStyle.Detail) // preloads, then fades
enum class ScrimStyle { Home, Detail, Dim }
@Composable fun SoftBackdrop(url: String?, modifier: Modifier = Modifier)        // 160x90 + blur + scrim
class SmallBlurTransformation(radius: Int = 8) : coil3.transform.Transformation
@Composable fun TitleLogo(logoUrl: String?, title: String, maxWidth: Dp, maxHeight: Dp, modifier: Modifier = Modifier) // text fallback, tint for dark logos
@Composable fun PillButton(text: String, @DrawableRes icon: Int?, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = true, supporting: String? = null)
@Composable fun RoundIconButton(@DrawableRes icon: Int, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 48.dp)
@Composable fun MetaBadge(text: String, modifier: Modifier = Modifier)
@Composable fun MetaLine(parts: List<String>, badge: String? = null, rating: String? = null, modifier: Modifier = Modifier)
@Composable fun PosterCard(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, imageUrl: String? = null,
    width: Dp = 140.dp, height: Dp = 210.dp, badgeCount: Int? = null, onFocused: (() -> Unit)? = null)   // compatible with the current one
@Composable fun WideCard(imageUrl: String?, fallbackText: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    fraction: Float? = null, watched: Boolean = false, onLongClick: (() -> Unit)? = null, onFocused: (() -> Unit)? = null)
@Composable fun CastCircle(cast: CastUi, modifier: Modifier = Modifier)
@Composable fun SidePanel(visible: Boolean, fromStart: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) // 320–360 dp, slide 200 ms, Back closes
@Composable fun ViewToggle(isList: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier)
// TopBar: same signature + `status: (@Composable () -> Unit)? = null` on the right; pill tabs
```
`CastUi` comes from T4 (`ui.catalog`); alternatively T5 takes three strings. Test: the logo luminance computation extracted as a pure function over `IntArray`. Done when: one `@Preview` per component; build green.

### T6. Home and menu
Files `ui/home/{HomeScreen,HomeHero,HeroRotator,HomeRows,SideMenu}.kt`, compact `LibraryStatusLine`, `strings_home.xml`.
```kotlin
@Composable fun HomeScreen(model: HomeModel, movies: List<CatalogItem>, shows: List<CatalogItem>, status: ScanStatus, tmdb: TmdbAvailability,
    hasFolder: Boolean, onOpen: (CatalogItem) -> Unit, onOpenCollection: (Int) -> Unit, onResume: (ContinueItem) -> Unit,
    onMenuAction: (MenuAction) -> Unit)
enum class MenuAction { PROFILE, REFRESH, NETWORK, SETTINGS, ABOUT }
class HeroRotator(pool: List<CatalogItem>, intervalMs: Long = 9_000, fadeMs: Int = 800)
```
MOVIES and TV SHOWS use T7's `CatalogPane`. Test: the rotator logic as a pure function (`next(index, size)`, set shuffled by seed).

### T7. Grid, list, collections
```kotlin
@Composable fun CatalogPane(entries: List<GridEntry>, countLabel: String, upFocus: FocusRequester, onOpen: (GridEntry) -> Unit,
    lastFocusedKey: String?, onFocusedKey: (String) -> Unit, isList: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier)
@Composable fun LibraryGrid(entries: List<GridEntry>, ...)   // 7 columns, §1.2
@Composable fun LibraryList(entries: List<GridEntry>, index: List<IndexEntry>, ...)   // §1.3 with AlphaIndexBar
@Composable fun CollectionGridScreen(entry: GridEntry.Collection, onOpen: (CatalogItem) -> Unit)
class ViewPrefs(context: Context) { val movieList: Flow<Boolean>; val showList: Flow<Boolean>; suspend fun set(section: MediaType, list: Boolean) }
```
Counters with `<plurals>` in `strings_catalog.xml`. Test: index navigation as a pure function (`letterFor(index)`, `targetIndex(letter)`).

### T8. Detail pages
Files `ui/detail/{MovieDetailScreen,ShowDetailScreen,SeasonTabs,EpisodeRow,CastRow,DetailActions,MorePanel}.kt`, `strings_detail.xml`.
```kotlin
@Composable fun MovieDetailScreen(model: MovieDetailModel?, onPlay: (file: FileRef, startMs: Long) -> Unit,
    onToggleFavorite: () -> Unit, onSetWatched: (Boolean) -> Unit, onClearProgress: () -> Unit)
@Composable fun ShowDetailScreen(model: ShowDetailModel?, onPlayEpisode: (EpisodeUi, startMs: Long) -> Unit,
    onToggleFavorite: () -> Unit, onSetWatched: (List<MediaRef>, Boolean) -> Unit)
```
Behavior from §1.4 and §1.5; "…" panel with `SidePanel`; `model == null` → "no longer available". Manual focus check.

### T9. Wiring
`FilmApp`: new `Screen`s + `rememberSaveableStateHolder`; `UserGraph.repository(context).start()`; mappers in `remember(lib, user)`; `Playback` with `ref` and `startMs` → `userRepo.reportPosition`; menu entries (Refresh library etc.); removal of `Screen.Menu` and `MainMenuScreen.kt`. `MainActivity.onStop` → `flush()`. `PlayerScreen`: `startPositionMs` and `onProgress`. Remove `PosterMapper`/`PosterItem` (and their test, replaced by `CatalogMapperTest`) only when nothing uses them any more. Done when everything is green, the profile APK installs, and Back restores focus.

### T10. Test on the stick and documentation (coordinator)
§6; update PLAN.md: §5 closed (title logo), F4/F5 notes with measurements, exceptions in the choices table (user state in JSON).

## 6. Test on the stick
Before EVERY key press: `adb -s <stick-ip>:5555 shell dumpsys window | grep mCurrentFocus` = `it.homecinema.tv`; keys with `input keyevent` (DPAD_*, DPAD_CENTER, BACK, MENU 82, MEDIA_PLAY_PAUSE 85); screenshots with `adb exec-out screencap -p`.
1. Install the debug build, `logcat -c`, launch. First launch: `FilmLibrary` log with ~63 details requested (schema update) and 0 searches; second launch: 0 requests.
2. Comparison with the photos: Home↔photo 6 (logo, 1 full row + next header, title and year under the posters); grid↔photo 4 (7 columns, counter, badge "3" on Back to the Future, toggle); list↔photo 5 (large poster, years or "3 movies", index without absent letters, "Le città di pianura" under C); movie page↔photos 3 and 2; show page↔photo 1 (season tabs, stills, S E, "Watched"). Check dark logos, titles without a logo, unmatched items (Doctor Who Special).
3. Focus: return to the same tile from a detail page (grid and list); A–Z index right/down/left; season→episodes→page B→up; Back in every state.
4. User state: favorite and reopen (Favorites row); mark watched; play for 3 minutes, exit, check Continue watching and Resume; beyond 90% → Watched; "Remove folder" ONLY with the user's OK (favorites must stay).
5. Smoothness on the profile build: `dumpsys gfxinfo it.homecinema.tv reset`, 20 DPAD_RIGHT and 10 DPAD_DOWN in the grid, then `dumpsys gfxinfo`; targets: slow frames < 10%, 90th percentile < 25 ms; same measurement during 3 backdrop changes on Home and with the key held down in the list.
6. Memory: `dumpsys meminfo` after 2 minutes (F2: 152 MB PSS; stay under ~220 MB), `getprop dalvik.vm.heapgrowthlimit`, image cache size.
7. TMDb key in the logs: count 0 (print only the number).

## 7. Risks and questions
Risks: tv-material `TabRow` with pills and change-on-focus + `focusRestorer`; `animateScrollToItem` on Home vs `BringIntoView` (fallback: `LocalBringIntoViewSpec`); low-quality/dark/non-PNG Italian logos; Italian ratings often missing; `w300` stills on 416 px tiles a bit soft; cost of the blur on first decode (< 5 ms); user state tied to keys (two versions of the same movie with different ids are not covered); `PlayerScreen` with `onProgress` touches a file tested in F1 → retest with the 4K file; cold start ~6 s in debug → measure on the profile build.
Questions (non-blocking, confirm at the first demo): 1) grid posters without a title below (photo 4) — recommendation: without; 2) minimal position saving already in F5 (two optional parameters in `PlayerScreen`) — recommendation: yes.

## Decisions confirmed by the user (2 Dec 2026)
1. Movies/TV Shows grid **without titles** under the posters (7 columns; title and year of the selected item in the header). On Home the rows keep the title and year below.
2. Minimal position saving **already in F5** (`PlayerScreen` with `startPositionMs` and `onProgress`); retest the 4K file after the change.
