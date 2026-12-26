# Plan F2: library (scanning, recognition, store, TMDb)

Designed by Opus on 1 Dec 2026, implemented by Sonnet agents. UI language at the time of this plan: Italian. No commits. Never log passwords, the TMDb key, hosts or user names.

## 1. Architecture

### 1.1 Deviations from PLAN.md
| PLAN.md | F2 | Reason |
|---|---|---|
| Room | **JSON file** `filesDir/library/library.json`, atomic write (tmp + `Files.move` ATOMIC_MOVE), kotlinx.serialization, behind `LibraryStore` | JVM tests without Robolectric; Room requires KSP (risky with Kotlin 2.4.21/AGP 9); the data is small. Room can be put behind the same interface in F5/F6 |
| Hilt | manual wiring in `LibraryGraph` | the code already works this way; Hilt requires KSP |
| WorkManager | coroutines in an app-bound scope (`SupervisorJob` + `Dispatchers.IO`) | the refresh is needed when the app opens, not in the background |
| TMDb in F3 | search, matching, metadata and images in **F2** | user request; manual correction and "Not recognized" stay in F3 (F2 already stores the candidates) |
| Coil | Coil 3 + `coil-network-okhttp`; OkHttp is the single HTTP client (TMDb too) | no Retrofit/Moshi/Ktor |

### 1.2 New dependencies (only T0 adds them)
`io.coil-kt.coil3:coil-compose`, `io.coil-kt.coil3:coil-network-okhttp`, `com.squareup.okhttp3:okhttp` 5.x, `org.jetbrains.kotlinx:kotlinx-serialization-json`, plugin `org.jetbrains.kotlin.plugin.serialization` (`version.ref = "kotlin"`), `kotlinx-coroutines-android`, `kotlinx-coroutines-test` (test).
Versions: not from memory. Take the latest stable from `https://repo1.maven.org/maven2/<group>/<artifact>/maven-metadata.xml`; check with `JAVA_HOME="$(/usr/libexec/java_home -v 17)" ./gradlew :app:dependencies --configuration debugRuntimeClasspath | grep -E "coil|okhttp|serialization|coroutines|kotlin-stdlib|androidx.compose"` that `kotlin-stdlib` does not exceed 2.4.21 and that Coil does not pull Compose beyond BOM 2026.11.01 or require a higher compileSdk (`checkDebugAarMetadata`); then run `assembleDebug testDebugUnitTest` and note the APK size growth. Fallback if Coil does not work: a minimal loader with OkHttp + `BitmapFactory` `inSampleSize` + `LruCache` + disk cache.

### 1.3 Packages (under `it.homecinema.tv`)
```
data/net/HttpClients.kt          (T0)
library/model/*.kt               (T0)
library/parse/*.kt               (T1)
library/scan/*.kt                (T2)
library/store/*.kt               (T3)
library/tmdb/TmdbHttpApi.kt...   (T4)
library/tmdb/TmdbMatcher.kt...   (T5)
library/LibraryRepository.kt, LibraryGraph.kt (T7)
ui/library/*.kt                  (T6)
FilmApplication.kt               (T0)
```

### 1.4 Flow
- `LibraryRepository.start(server)` reads the JSON right away and publishes the saved library (Home fills up without network), then `refresh`.
- `refresh`: walks SMB sequentially (IO) → classification (Default) → merge → save → TMDb with at most 3 items in parallel and ~20 requests/s; during TMDb it saves and publishes every 5 items. A `Mutex` prevents two refreshes at the same time (the second is ignored).
- When it runs: at startup from `FilmApp`; in `MainActivity.onStart` at most every 15 minutes; from the "Refresh library" menu entry (which also forces NOT_FOUND/ERROR items).
- The walk uses `SmbManager.listForScan`, which never calls `reset()` (it must not close the player's session).

## 2. Tasks

### Shared files, single owner
| File | Owner |
|---|---|
| `gradle/libs.versions.toml`, root `build.gradle.kts`, `app/build.gradle.kts`, `AndroidManifest.xml`, `FilmApplication.kt`, `library/model/*`, `data/net/HttpClients.kt` | T0 |
| `data/smb/SmbManager.kt` | T0 (only the `modifiedMs` field), then T2 (`listForScan`) |
| `NOTICE` | T1 |
| `res/values/strings.xml` | nobody: each task creates `res/values/strings_<task>.xml` |
| `ui/FilmApp.kt`, `MainActivity.kt`, `ui/MainMenuScreen.kt` | T7 |
| `ui/home/HomeScreen.kt`, `ui/components/PosterCard.kt` | T6 |
| `PLAN.md`, `README.md` | T8 (coordinator) |

Whoever needs a new dependency asks the coordinator and does not touch the Gradle files.
Waves: 0 = T0 alone; 1 = T1–T6 in parallel (they compile only against `library/model`, with fakes in the tests); 2 = T7; 3 = test on the stick.

### T0. Dependencies, shared models
Modifies: `libs.versions.toml`, the two `build.gradle.kts` files (serialization plugin + dependencies from §1.2), `AndroidManifest.xml` (`android:name=".FilmApplication"`), `SmbManager.kt`:
```kotlin
data class SmbEntry(val name: String, val path: String, val isFolder: Boolean, val size: Long, val modifiedMs: Long = 0L)
```
`list()` fills `modifiedMs` with `info.lastWriteTime.toEpochMillis()`; existing callers do not change.

Creates:
`FilmApplication.kt`: `class FilmApplication : Application(), SingletonImageLoader.Factory`; ImageLoader: network `OkHttpNetworkFetcherFactory(callFactory = { HttpClients.okHttp })`, memory `maxSizePercent(context, 0.15)`, disk `cacheDir/images` 250 MB, `crossfade(true)`.
`data/net/HttpClients.kt`: `object HttpClients { val okHttp: OkHttpClient }` connect 10 s, read 20 s, User-Agent `Kinora/<versionName> (Android TV)`, no logging interceptor.

`library/model/Scan.kt`:
```kotlin
data class RemoteEntry(val name: String, val path: String, val isFolder: Boolean, val size: Long, val modifiedMs: Long)
fun interface RemoteLister { @Throws(IOException::class) fun list(path: String): List<RemoteEntry> } // blocking, IO thread
/** dirs = names of the folders from the drive (included) down to the file. File in the root: emptyList(). */
data class ScannedFile(val path: String, val name: String, val size: Long, val modifiedMs: Long, val dirs: List<String>)
/** Direct child of the saved folder. */
data class TopEntry(val name: String, val path: String, val isFolder: Boolean, val files: List<ScannedFile>)
data class WalkResult(val entries: List<TopEntry>, val failedDirs: List<String>)
```
`library/model/Recognition.kt`:
```kotlin
enum class MediaKind { MOVIE, EPISODE }
data class ParsedName(
    val kind: MediaKind, val title: String, val year: Int?, val yearConfident: Boolean,
    val season: Int? = null, val episode: Int? = null, val episodeEnd: Int? = null, val tmdbId: Int? = null,
)
data class RecognizedEpisode(val file: ScannedFile, val season: Int, val episode: Int?, val episodeEnd: Int?)
sealed interface Recognized {
    val key: String
    data class Movie(override val key: String, val title: String, val year: Int?, val altTitles: List<String>,
                     val tmdbId: Int?, val files: List<ScannedFile>) : Recognized
    data class Show(override val key: String, val title: String, val year: Int?, val altTitles: List<String>,
                    val tmdbId: Int?, val episodes: List<RecognizedEpisode>) : Recognized
}
object TitleFold { fun fold(s: String): String } // NFD without diacritics, lowercase, only letters and digits with single spaces
object LibraryKeys {
    fun movie(title: String, year: Int?, tmdbId: Int? = null): String // "m:tmdb:123" or "m:<fold>:<year|>"
    fun show(title: String, tmdbId: Int? = null): String              // "s:tmdb:123" or "s:<fold>"
}
```
`library/model/Library.kt` (`@Serializable`):
```kotlin
@Serializable data class Library(val version: Int = 1, val sourceId: String, val lastScanMs: Long? = null,
    val movies: List<MovieItem> = emptyList(), val shows: List<ShowItem> = emptyList(),
    val searchCache: Map<String, CachedSearch> = emptyMap())
@Serializable data class FileRef(val path: String, val size: Long, val modifiedMs: Long)
@Serializable enum class MatchStatus { PENDING, MATCHED, LOW_CONFIDENCE, NOT_FOUND, NO_KEY, ERROR }
@Serializable data class MatchState(val status: MatchStatus = MatchStatus.PENDING, val attempts: Int = 0,
    val lastAttemptMs: Long? = null, val candidateIds: List<Int> = emptyList())
@Serializable data class CastMember(val name: String, val character: String? = null, val profilePath: String? = null)
@Serializable data class MovieMeta(val tmdbId: Int, val title: String, val originalTitle: String?, val overview: String?,
    val releaseDate: String?, val runtimeMin: Int?, val genres: List<String>, val posterPath: String?,
    val backdropPath: String?, val cast: List<CastMember>, val voteAverage: Double?, val fetchedMs: Long)
@Serializable data class MovieItem(val key: String, val localTitle: String, val year: Int?, val altTitles: List<String> = emptyList(),
    val files: List<FileRef>, val addedMs: Long, val meta: MovieMeta? = null, val match: MatchState = MatchState())
@Serializable data class EpisodeMeta(val season: Int, val episode: Int, val title: String?, val overview: String?,
    val stillPath: String?, val airDate: String?)
@Serializable data class EpisodeItem(val file: FileRef, val season: Int, val episode: Int?, val episodeEnd: Int?,
    val meta: EpisodeMeta? = null)
@Serializable data class SeasonMeta(val number: Int, val name: String?, val overview: String?, val posterPath: String?, val episodeCount: Int?)
@Serializable data class ShowMeta(val tmdbId: Int, val title: String, val originalTitle: String?, val overview: String?,
    val firstAirYear: Int?, val genres: List<String>, val posterPath: String?, val backdropPath: String?,
    val cast: List<CastMember>, val seasons: List<SeasonMeta>, val fetchedMs: Long)
@Serializable data class ShowItem(val key: String, val localTitle: String, val year: Int?, val altTitles: List<String> = emptyList(),
    val episodes: List<EpisodeItem>, val addedMs: Long, val meta: ShowMeta? = null, val match: MatchState = MatchState())
@Serializable data class CachedSearch(val ids: List<Int>, val atMs: Long)
```
`library/model/Status.kt`:
```kotlin
sealed interface ScanStatus {
    data object Idle : ScanStatus
    data class Scanning(val folders: Int) : ScanStatus
    data class Matching(val done: Int, val total: Int) : ScanStatus
    data class Done(val atMs: Long, val added: Int, val removed: Int) : ScanStatus
    data class Offline(val atMs: Long, @StringRes val message: Int) : ScanStatus // from smbErrorMessage()
}
enum class TmdbAvailability { AVAILABLE, NO_KEY, INVALID_KEY, UNREACHABLE }
```
`library/tmdb/TmdbApi.kt` (interface only; the language is chosen when the implementation is created, it-IT by default):
```kotlin
data class TmdbCandidate(val id: Int, val title: String, val originalTitle: String, val year: Int?,
    val popularity: Double, val originCountries: List<String> = emptyList())
data class ShowDetails(val meta: ShowMeta, val episodes: List<EpisodeMeta>) // only the requested seasons
interface TmdbApi {
    suspend fun searchMovies(query: String, year: Int?): List<TmdbCandidate>
    suspend fun searchShows(query: String, year: Int?): List<TmdbCandidate>
    suspend fun movie(id: Int, nowMs: Long): MovieMeta
    suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails
}
sealed class TmdbException(message: String) : IOException(message) {
    class Unauthorized : TmdbException("tmdb 401")
    class NotFound : TmdbException("tmdb 404")
    class RateLimited(val retryAfterS: Int) : TmdbException("tmdb 429")
    class Server(val code: Int) : TmdbException("tmdb $code")
    class Network(kind: String) : TmdbException("tmdb network $kind") // kind = class name, never the URL
}
```
**Collecting the real file listing (debug only, temporary):** after the folder is saved, `Log.d("FilmScan", ...)` of the recursive tree down to 4 levels (relative path, size, date); never host/user/password. Collect it with `adb logcat -d -s FilmScan`. The file with personal names stays local (not in git without the user's OK). If inconvenient in T0, do it with the T2 log.
Done when: `assembleDebug` and `testDebugUnitTest` are green; versions are noted in the catalog with a comment.

### T1. Name recognition (pure logic, ported from NOVA)
Files: `library/parse/{ReleaseTags,NameCleaner,EpisodePatterns,MediaNameParser,FolderClassifier}.kt`, `NOTICE`, tests in `app/src/test/java/it/homecinema/tv/library/parse/`, resources in `app/src/test/resources/library/` (copies of NOVA's `movie_test_cases.csv` and `scraper_test_cases.csv`, with attribution).
```kotlin
object NameCleaner {
    fun stripExtension(name: String): String
    fun removeLeadingNumbering(s: String): String             // "1. Movie" -> "Movie", at most 3 digits
    fun cutAtGarbage(s: String): String                      // cuts at the first release tag
    fun normalizeSeparators(s: String): String               // . _ -> space, "E.T." -> "ET", typographic apostrophes -> '
    data class YearSplit(val title: String, val year: Int?, val confident: Boolean, val yearAtStart: Boolean)
    fun extractYear(s: String, currentYear: Int): YearSplit
    fun displayTitle(clean: String): String                  // all lowercase -> only the first letter capitalised
}
object EpisodePatterns {
    data class EpisodeMatch(val show: String, val season: Int, val episode: Int, val episodeEnd: Int?)
    fun matchFile(nameNoExt: String): EpisodeMatch?          // show is empty if the name starts with S01E01
    data class SeasonMarker(val show: String?, val season: Int)
    fun matchSeasonFolder(folderName: String): SeasonMarker? // "Season 2", "Stagione 2", "S02", "Alice.in.Borderland.S03.1080p..."
    fun matchEpisodeOnly(nameNoExt: String): Int?            // "E01", "Ep 1", "Episodio 1", "01"; only inside a season folder
}
object MediaNameParser {
    fun parseFile(fileName: String, currentYear: Int): ParsedName
    fun parseFolder(folderName: String, currentYear: Int): ParsedName
}
object FolderClassifier { fun classify(entries: List<TopEntry>, currentYear: Int): List<Recognized> }
```
Tests: table in §3.3, NOVA's CSVs (French-only cases `@Ignore`d with a reason), classification with hand-built `TopEntry` trees. NOTICE: entry "`library/parse/*`: logic derived from aos-MediaLib (NOVA), `ParseUtils`, `ShowUtils`, `TvShow*Matcher`, `Movie*Matcher`, commit <from `git -C …/MediaLib log -1`>. Copyright 2017 Archos SA, 2020-2026 Courville Software. Apache License 2.0. Modified."
NOVA licenses checked: the files to port are Apache 2.0.
Done when: all §3.3 cases pass; no regex uses `\p{Punct}` (on Android regexes go through ICU and `\p{Punct}` changes meaning: use explicit separator classes).
NOVA sources (read-only): the scratchpad folder of the planning session, under `nova-src/MediaLib/` (`src/com/archos/mediascraper/preprocess/ParseUtils.java`, `ShowUtils.java`, `doc/SCRAPE.md`, `test/resources/*.csv`). NOVA's tag lists are designed for French and lack `ITA`, `iTA`, `SUBITA`, `JAP`, `AMZN`, `NF`, `WEB-DL`, `DDP5.1`, `10bit`, `H265`: see §3.2.

### T2. SMB folder walk
Files: `library/scan/{SmbWalker,SmbRemoteLister}.kt`, `data/smb/SmbManager.kt` (adds `listForScan`), test `library/scan/SmbWalkerTest.kt`.
```kotlin
// In SmbManager: same filters as list() (hidden, "." and "$", video only), but without retry and without reset():
fun listForScan(server: SmbServer, path: String): List<SmbEntry>
class SmbRemoteLister(private val server: SmbServer) : RemoteLister
class SmbWalker(private val lister: RemoteLister, private val maxDepth: Int = 4) {
    /** Throws only if the root cannot be read. A subfolder that cannot be read goes into failedDirs. */
    @Throws(IOException::class) fun walk(root: String, onFolder: (Int) -> Unit = {}): WalkResult
}
```
Rules: skip folders named (case-insensitive) `sample`, `samples`, `extra`, `extras`, `bonus`, `featurettes`, `trailers`, `behind the scenes`, `$recycle.bin`, `system volume information`; skip files with a `sample` token under 500 MB and files under 1 MB. Debug: `FilmScan` log with folder/file counts and time (names only with the same debug option as T0).
Tests: maximum depth; skipped folders; a failing subfolder → `failedDirs` and the rest continues; failing root → exception; correct `dirs` and `path`.
Done when: tests green, `list()` unchanged (`SmbRetryPolicyTest` stays green).

### T3. Store and merge
Files: `library/store/{LibraryStore,JsonLibraryStore,LibraryMerger}.kt`, tests `JsonLibraryStoreTest`, `LibraryMergerTest`.
```kotlin
interface LibraryStore { suspend fun load(): Library?; suspend fun save(library: Library); suspend fun clear() }
class JsonLibraryStore(private val file: File) : LibraryStore
// Json { ignoreUnknownKeys = true; explicitNulls = false }. Write to .tmp, then Files.move ATOMIC_MOVE + REPLACE_EXISTING.
// Unreadable file, or one with a version higher than supported: renamed to .bad, load() returns null.
object LibraryMerger {
    data class Result(val library: Library, val added: Int, val removed: Int)
    fun merge(previous: Library?, sourceId: String, walk: WalkResult, recognized: List<Recognized>, nowMs: Long): Result
}
```
Rules: same key → keep `meta`, `match`, `addedMs`; update files and episodes; episode with the same (season, episode) pair → keep the `meta`; same path with different size/date → update the `FileRef`, metadata stays; items with files under a folder in `walk.failedDirs` → kept as they were and not counted as removed; item with no files left → removed; new → `addedMs = nowMs`, `PENDING`; different `sourceId` → start from scratch.
Done when: identical save and reload, corrupt file, unknown fields and all merge rules are covered.

### T4. TMDb client
Files: `library/tmdb/{TmdbCredential,TmdbHttpApi,TmdbDto,RateLimiter,TmdbImages}.kt`, tests and hand-written sample JSON responses in `test/resources/tmdb/`.
```kotlin
class TmdbCredential private constructor(private val value: String) {
    val isBearer: Boolean                       // v4 token ("eyJ…") -> Authorization header; otherwise api_key in the query
    override fun toString() = "TmdbCredential(***)"
    companion object { fun from(raw: String?): TmdbCredential? } // empty or whitespace-only -> null
}
fun interface HttpTransport { suspend fun get(url: HttpUrl, headers: Map<String, String>): HttpResult }
data class HttpResult(val code: Int, val body: String, val retryAfterS: Int?)
class OkHttpTransport(client: OkHttpClient) : HttpTransport
// Every IOException becomes TmdbException.Network(e.javaClass.simpleName); the original message does not propagate.
class TmdbHttpApi(credential: TmdbCredential, transport: HttpTransport, limiter: RateLimiter = RateLimiter(20)) : TmdbApi
class RateLimiter(permitsPerSecond: Int) { suspend fun acquire() }
object TmdbImages {
    fun poster(path: String?): String?   // https://image.tmdb.org/t/p/w342$path
    fun backdrop(path: String?): String? // w1280
    fun still(path: String?): String?    // w300
    fun profile(path: String?): String?  // w185
}
```
Calls (language shown as it-IT, the default; since the metadata language setting it is the chosen one): movie search `/3/search/movie?query=&year=&language=it-IT&include_adult=false`; TV search `/3/search/tv?query=&first_air_date_year=&language=it-IT`; movie `/3/movie/{id}?language=it-IT&append_to_response=credits,translations`; TV show `/3/tv/{id}?language=it-IT&append_to_response=credits,translations,season/1,season/3` with only the seasons present locally, at most 20 appended per call. **To verify with a real call:** that `season/N` in `append_to_response` returns the episodes; otherwise `/3/tv/{id}/season/{n}`. Empty Italian overview → the `en` one from the translations. Cast: first 15. 429: wait `Retry-After` (default 2 s), at most 2 retries. 5xx: one retry after 1 s.
Tests: response conversion; 401/404/429/500 → correct exception; English overview fallback; **the key does not leak**: a fake `HttpTransport` throws `IOException("…api_key=SECRET…")` and neither `message`, nor `toString()`, nor the stack of the `TmdbException` contains `SECRET`; `TmdbCredential.toString()`.
Done when: tests green and no `Log` call with a URL or key.

### T5. TMDb matching and enrichment
Files: `library/tmdb/{TmdbMatcher,MetadataEnricher}.kt`, tests with a fake `TmdbApi`.
```kotlin
object TmdbMatcher {
    data class Scored(val candidate: TmdbCandidate, val distance: Int)
    sealed interface Pick { data class Confident(val id: Int) : Pick; data class Low(val ids: List<Int>) : Pick; data object None : Pick }
    fun rank(query: String, year: Int?, candidates: List<TmdbCandidate>, isShow: Boolean): List<Scored>
    fun pick(query: String, year: Int?, ranked: List<Scored>): Pick
    fun levenshtein(a: String, b: String): Int  // hand-written
}
class MetadataEnricher(private val api: TmdbApi?, private val clock: () -> Long, private val parallelism: Int = 3) {
    data class Result(val library: Library, val availability: TmdbAvailability)
    /** Does not throw for TMDb errors. onUpdate is called every 5 items. force=true also retries NOT_FOUND and ERROR. */
    suspend fun enrich(library: Library, force: Boolean = false,
                       onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
                       onUpdate: suspend (Library) -> Unit = {}): Result
}
```
Rules in §3.4 and §3.5. Tests: matcher cases; without a key no calls and `NO_KEY`; 401 stops everything → `INVALID_KEY`; network error → `ERROR` state and `UNREACHABLE`; a cached search does not repeat the call; an item with a `tmdbId` from the name does no searches; for a show only the seasons present locally are requested; two items with the same id are merged.

### T6. Minimal UI
Files: `ui/library/{PosterItem,LibraryGrid,LibraryStatusLine}.kt`, `ui/components/PosterCard.kt`, `ui/home/HomeScreen.kt`, `res/values/strings_library.xml`, test `PosterItemTest`.
```kotlin
data class PosterItem(val key: String, val title: String, val year: Int?, val posterUrl: String?, val unmatched: Boolean)
object PosterMapper { fun movies(lib: Library?): List<PosterItem>; fun shows(lib: Library?): List<PosterItem> } // ordered by TitleFold, TMDb title if present
@Composable fun PosterCard(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, imageUrl: String? = null)
// Coil AsyncImage, ContentScale.Crop; with no image or on error the title stays centred (as today). Sizes unchanged.
@Composable fun LibraryGrid(items: List<PosterItem>, onClick: (String) -> Unit, upFocus: FocusRequester, modifier: Modifier = Modifier)
// foundation LazyVerticalGrid, 6 columns, title below the card
@Composable fun LibraryStatusLine(status: ScanStatus, tmdb: TmdbAvailability, modifier: Modifier = Modifier)
@Composable fun HomeScreen(movies: List<PosterItem>, shows: List<PosterItem>, status: ScanStatus, tmdb: TmdbAvailability,
                           hasFolder: Boolean, onMenu: () -> Unit, onMovie: (String) -> Unit, onShow: (String) -> Unit)
```
Content: HOME = status line, then the "Movies" and "TV Shows" rows (the 20 most recent by `addedMs`); "Continue watching" hidden until F6. MOVIES / TV SHOWS = `LibraryGrid`. Focus stays as it is today: `focusProperties { up = selectedTabFocus }` and initial focus on the first tile. Empty states: no folder, scan in progress, empty folder.
Strings in `strings_library.xml`: `row_movies` "Movies"; `row_series` "TV Shows"; `library_no_folder` "No saved folder. Add one from Menu > Network."; `library_scanning` "Updating library…"; `library_empty` "No movies or TV shows found in the folder."; `status_matching` "Metadata: %1$d of %2$d"; `status_offline` "%1$s Showing the saved library."; `tmdb_no_key` "TMDb metadata unavailable: no API key configured. Titles come from file names."; `tmdb_invalid_key` "The TMDb key is not valid. Titles come from file names."; `tmdb_unreachable` "TMDb unreachable: missing metadata will be downloaded at the next launch."; `menu_refresh_library` "Refresh library"; `tmdb_attribution` "This product uses the TMDB API but is not endorsed or certified by TMDB.".
Done when: build green (except the compilation of `FilmApp.kt`, which is adapted in T7), `PosterItemTest` green. Until T7 FilmApp does not compile: T6 leaves a note for T7.

### T7. Repository and wiring
Files: `library/{LibraryRepository,LibraryGraph}.kt`, `ui/FilmApp.kt`, `MainActivity.kt`, `ui/MainMenuScreen.kt`, test `LibraryRepositoryTest` (`runTest`, fakes).
```kotlin
fun sourceIdOf(server: SmbServer): String // SHA-256 of host/share/folder in lowercase, first 16 hex characters; never the user
class LibraryRepository(
    private val store: LibraryStore, private val listerFor: (SmbServer) -> RemoteLister,
    private val enricher: MetadataEnricher, private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis, private val currentYear: () -> Int,
) {
    val library: StateFlow<Library?>; val status: StateFlow<ScanStatus>; val tmdb: StateFlow<TmdbAvailability>
    fun start(server: SmbServer?)                              // loads from disk; if server is not null, refresh
    fun refresh(server: SmbServer, force: Boolean = false): Job // ignored if one is already running
    fun clear(): Job                                           // used by "Remove folder"
}
object LibraryGraph { fun repository(context: Context): LibraryRepository }
// api = TmdbCredential.from(BuildConfig.TMDB_API_KEY)?.let { TmdbHttpApi(it, OkHttpTransport(HttpClients.okHttp)) }
```
`refresh` steps: 1) `Scanning`, `SmbWalker(listerFor(server)).walk(server.folder)`; 2) if the root fails: `Offline(smbErrorMessage(e))`, saved library left intact; 3) `FolderClassifier.classify`, `LibraryMerger.merge`, save, publish; 4) `Matching`, `enricher.enrich`, save, `Done`.
Wiring in `FilmApp`: when `server` loads → `repo.start(server)`; after `onConnected` with a different folder → `refresh` (the different `sourceId` clears the library in the merger); `onRemove` → `repo.clear()`; HomeScreen receives the states with `collectAsState`; `onMovie` opens `Screen.Video(SmbEntry(...))` on the movie's first file (existing screen, not a new player); `onShow` does nothing for now (detail in F5). Menu: "Refresh library" row → `refresh(server, force = true)` and back to Home. `MainActivity.onStart`: `refresh` if the last scan is more than 15 minutes old. `FilmLibrary` log: durations, counts, number of TMDb requests; never URLs, key, host or user.
Tests: saved library first, then the updated one; unreachable root → `Offline` and library unchanged; two simultaneous `refresh` calls → only one starts; changed `sourceId` → library cleared.
Done when: `assembleDebug` and all tests green.

### T8. Test on the stick and documentation (coordinator)
Procedure §4.3, then update PLAN.md (choices table, "F2 notes" section with measurements, list of what was not recognized) and README (test command, log tags).

## 3. Recognition rules

### 3.1 From folder to content (FolderClassifier)
**Units.** Every direct child of the saved folder is a unit. A folder with no videos of its own, with at least 2 subfolders and no season folder is a container (e.g. "Shows/ShowA, ShowB", "Saga/Movie1, Movie2"): each subfolder becomes a unit, down to at most 3 levels.
**The type is decided by the content, not by the name.** It is a show if at least one holds: a file matches `EpisodePatterns.matchFile`; there is a season subfolder; the folder itself has a season marker (`…S03…`, "Stagione 2").
In a show: title from the folder name, cleaned and cut before Sxx (if missing or empty, the most frequent name among the files); alternative titles = different show names found in the files (so "blood of my blood" carries "Outlander Blood of My Blood"); season from the file, then from the season folder, then from the marker in the unit name, otherwise 1; episode from the file, in a season folder `matchEpisodeOnly` is enough, otherwise `null` (ordered by name); year from the show folder, then from the season folder, then from the files.
Otherwise the unit contains **movies**. Extras are removed (files under 300 MB when there is one over 1 GB, or with the tokens `trailer`, `featurette`, `intervista`, `deleted`). Then:
- **1 main file** → one movie. Title from the folder if after cleaning it has at least one letter; file title as alternative; year from the folder, otherwise from the file.
- **Several main files** → if the cleaned file titles coincide and there are `cd1`/`cd2`, `disc1`, `disk1` tokens: one movie with several files; otherwise **each file is a movie**, with title and year from its own name (the Back to the Future case; the tokens Trilogy, Collection, Saga, Trilogia, Quadrilogy, Ultimate in the folder name confirm the collection). A file with an empty title (`01.mkv`) takes the folder title plus ` (n)`; its key uses the path to stay unique.
**Keys** with `LibraryKeys`. Different units with the same key are merged (same show in two folders, two versions of the same movie). After TMDb, T5 also merges items with the same `tmdbId`.
**Explicit id:** `{tmdb-123}` or `[tmdbid-123]` in the name fixes the TMDb id (Jellyfin/Plex convention).
**.nfo:** not read in F2 (the video filter excludes them; the app never writes to the share).

### 3.2 From name to title (MediaNameParser), in order
1. Remove the extension and take `tmdbId` if present.
2. **Episode check** on the name cut at the first tag and with normalised separators. Patterns: `S01E01` (with optional `E02` as `episodeEnd`); `1x01` excluding `x264`, `x265`, `x720`; 4-digit `SSEE` with NOVA's protection against years (19xx/20xx), against numbers preceded by `x` and against a year right after; `Episodio`, `Ep`, `E` + number. The `foo.103` pattern stays excluded as in NOVA (it protects "crime 101").
3. Remove the leading numbering (max 3 digits).
4. **Year:** first `(YYYY)` = confident; then isolated 4-digit numbers searched backwards in the part before the tags, if not found anywhere in the name but not confident; valid years 1906 … current year + 1 (current year passed as a parameter); year at the start with a remainder ≥ 2 characters: keep the whole title and `yearAtStart` ("2001 A Space Odyssey"); remainder < 2 characters: the number is the title ("1917", "2012"); "Blade Runner 2049" alone: 2049 is not a valid year, it stays in the title; "Blade.Runner.2049.2017.1080p": year 2017.
5. **Release tags** (`ReleaseTags`): start from NOVA's lists and add — *with exact case*: `ITA`, `iTA`, `SUBITA`, `SUB-ITA`, `SUB`, `ENG`, `JAP`, `JPN`, `KOR`, `GER`, `SPA`, `NF`, `AMZN`, `DSNP`, `ATVP`, `HMAX`, `DV`, `DoVi`, `WEB-DL`, `WEBDL`, `WEBRip`, `REPACK`, `PROPER`, `iNTERNAL`; also kept with exact case: `IT`, `EN`, `HD`, `TS`, `REAL` (they protect the movie *It*) — *case-insensitive*: `ac3`, `eac3`, `ddp`, `ddp5 1`, `dd5 1`, `aac2 0`, `10bit`, `hdr10plus`, `h265`, `h 265`, `h264`, `remux`, `uhd`, `2160p`, `dts-hd`. Cut at the first tag; the trailing group (`-MeM`, `-TheBlackKing`) disappears with the cut.
6. **Separators:** dots and underscores → spaces; "E.T." → "ET"; apostrophes stay; square brackets detached from the word are removed. Explicit class, no `\p{Punct}`.
7. **Season folder:** `(?i)(?:^|[\s._-])(?:s|season|stagione|stag)[\s._-]?(\d{1,2})(?!\d|\s*e\d)` (the separator before `s` is mandatory: "Ocean's 8" is not a season).

### 3.3 Real cases and expected results (to become tests)
| Input | Expected |
|---|---|
| folder `A Complete Unknown` with `A.Complete.Unknown.2024.iTA.ENG.AC3.1080p…mkv` | Movie "A Complete Unknown", 2024 |
| `Alice.in.Borderland.S03.1080p.REPACK.ENG.ITA.JAP.H265-TheBlackKing` with `Alice.in.Borderland.S03E01…` (also `S03E01.mkv` or `01.mkv`) | Show "Alice in Borderland", season 3, episodes 1…n |
| `Back.to.the.Future.The Ultimate Trilogy.2160p.UHD.BluRay.x265.10bit.HDR.DTS-MeM` with `Back.to.the.Future.1985…`, `…Part.II.1989…`, `…Part.III.1990…` | 3 movies: "Back to the Future" 1985, "Back to the Future Part II" 1989, "Back to the Future Part III" 1990 ("Part II" is not removed) |
| `black bag` | Movie "Black bag", no year |
| `blood of my blood` with `S01E0x` files | Show "Blood of my blood", alternative from the files |
| `citta di pianura` | Movie "Citta di pianura"; the accent-free comparison finds "Città di pianura" |
| `contact` | Movie "Contact", no year |
| `crime 101` | **Movie** "Crime 101", not an episode |
| `It.2017.iTA.ENG.1080p` / `It (2017)` | Movie "It", 2017 |
| `Ocean's.8.2018.1080p` | Movie "Ocean's 8", 2018 |
| `1917.2019.mkv`, `2001 A Space Odyssey.mkv`, `Class of 1999`, `Blade Runner 2049` | as in NOVA's CSVs |
| `Show.S01E01E02` | episode 1, `episodeEnd` 2 |
| folder `Serie X` with `Stagione 1/Episodio 3.mkv` | season 1, episode 3 |
| `Movie.CD1.avi` + `Movie.CD2.avi` | 1 movie with 2 files |
| file `sample.mkv` of 50 MB, folder `Extras` | ignored |

### 3.4 TMDb search and choice
**Movies:** at most 3 searches, results merged into one list: 1) title with year, if there is one; 2) title without year if step 1 gives no confident result or the year was not confident; 3) each alternative title without year until a confident one comes out. With `yearAtStart` the order is reversed. Then one detail call.
**TV shows:** search with the year, then without, then with the alternatives; then detail with the seasons present locally.
**Scoring** (`rank`) on folded texts (no accents or punctuation): distance = minimum of Levenshtein(query, title) and Levenshtein(query, original title); if the query equals the part before `:` (acronym) or the part after `:`/` - ` (Outlander: Blood of My Blood), distance 0; if all query words are in the title, distance at most the number of extra words; trailing Roman numeral as in SCRAPE.md §5.5; with a year in the query: same year or ±1 no penalty, otherwise +5.
**Order:** distance, then popularity descending, then date present before absent, then older date. Remake exception (SCRAPE.md §5.2): movies only, no year, title > 3 characters.
**Choice** (`pick`): distance 0, or distance ≤ max(2, 20% of the length) with the first result distinct from the second → `Confident`; a result exists but does not satisfy the rule → `Low` (take the first anyway and store `LOW_CONFIDENCE` with the first 5 ids for F3); no result → `NOT_FOUND`. Expected: "contact" → Contact (1997) by popularity, distance 0; "Silo" → the 2023 show. Shows with an exactly equal title and retry when the episode is missing (SCRAPE.md §7.2, 7.4, 7.5) are deferred to F3.

### 3.5 Cache, limits, errors
- Searches: `searchCache` with key `movie|it|<fold>|<year>` or `tv|…`, valid for 30 days.
- Matches: `MATCHED` is not searched again; metadata is not re-downloaded in F2.
- Retries: `NOT_FOUND` after 7 days or on "Refresh library"; `ERROR` on every scan; `NO_KEY` as soon as a key appears.
- Limits: max 3 items in parallel, ~20 requests/s, 429 with `Retry-After`. First time ≈ 150–250 requests, under a minute. Later scans: 0 requests if nothing is new (the log must show it).
- Missing key (release or empty `local.properties`): `api = null`, no calls, `NO_KEY`; name recognition works, posters show the title. A screen for the user's own key is deferred to F7 (entry point: `TmdbCredential.from(...)`).
- 401: enrichment stops, `INVALID_KEY`. TMDb network absent: `ERROR` on the items, `UNREACHABLE`; the library is shown and images come from the Coil cache. PC off: `Offline` with the `smbErrorMessage` text; library, metadata and images stay.
- Privacy: only the cleaned title and year go to TMDb, never paths, hosts or users; the key is never in logs or error messages, no `toString()` exposes it; image URLs do not contain the key.

## 4. Tests
Command: `JAVA_HOME="$(/usr/libexec/java_home -v 17)" ./gradlew testDebugUnitTest`.
T1 `NameCleanerTest`, `EpisodePatternsTest`, `MediaNameParserTest`, `FolderClassifierTest`; T2 `SmbWalkerTest`; T3 `JsonLibraryStoreTest`, `LibraryMergerTest`; T4 `TmdbHttpApiTest` (with a test that the key does not leak); T5 `TmdbMatcherTest`, `MetadataEnricherTest`; T6 `PosterItemTest`; T7 `LibraryRepositoryTest`. `SmbRetryPolicyTest`, `SmbPathsTest` and the other existing tests stay green.

### Test on the stick (T8)
Before EVERY key press: `adb -s <stick-ip>:5555 shell dumpsys window | grep mCurrentFocus` must show the app's package (`it.homecinema.tv`). 1) install, `logcat -c`, launch. 2) First scan: walk duration, TMDb duration, requests, result for each of the 61 entries; no crash; ≥ 95% recognition checked by hand. 3) Screenshots of HOME, MOVIES, TV SHOWS; focus. 4) Close and reopen: library shown before the scan ends; second scan with 0 TMDb requests. 5) Incremental: add/rename a movie, "Refresh library". 6) TMDb unreachable: `settings put global http_proxy 127.0.0.1:1`, then RESTORE with `:0`. 7) PC unreachable: only with the user's OK. 8) No key: build with an empty `tmdb.apiKey`. 9) Key in the logs: `adb logcat -d | grep -cF "$KEY"` = 0 (print only the count). 10) `dumpsys meminfo`. 11) From the movie tile the existing screen opens; a scan during playback does not interrupt it.

## 5. Open risks
Versions of Coil 3/OkHttp 5/serialization with AGP 9.5.3 + Kotlin 2.4.21 + compileSdk 37.1 (T0); `season/N` in `append_to_response`; TLS on Fire OS 7 towards `api.themoviedb.org` and `image.tmdb.org`; heuristics on short names (`LOW_CONFIDENCE`, manual correction in F3); NTFS modification date; bandwidth effect of a scan during playback; JSON store up to a few thousand episodes, beyond that Room behind `LibraryStore`; the real file listing contains personal names and stays local.
