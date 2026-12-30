package it.homecinema.tv.library

import android.content.Context
import it.homecinema.tv.BuildConfig
import it.homecinema.tv.data.net.HttpClients
import it.homecinema.tv.data.smb.DebugListing
import it.homecinema.tv.data.tmdb.MetadataLanguageStore
import it.homecinema.tv.data.tmdb.TmdbKeyStore
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.store.SourceStores
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.library.tmdb.MetadataLanguageSetting
import it.homecinema.tv.library.tmdb.OkHttpTransport
import it.homecinema.tv.library.tmdb.RateLimiter
import it.homecinema.tv.library.tmdb.TitleSearch
import it.homecinema.tv.library.tmdb.TmdbApi
import it.homecinema.tv.library.tmdb.TmdbCredential
import it.homecinema.tv.library.tmdb.TmdbHttpApi
import it.homecinema.tv.library.tmdb.TmdbKeyManager
import it.homecinema.tv.library.tmdb.TmdbKeyRules
import it.homecinema.tv.profile.ActiveProfilePrefs
import it.homecinema.tv.profile.ProfileGraph
import it.homecinema.tv.source.LocalBackend
import it.homecinema.tv.source.ServerType
import it.homecinema.tv.source.SourceBackends
import it.homecinema.tv.source.SourceGraph
import it.homecinema.tv.ui.settings.LanguagePrefs
import java.io.File
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Manual wiring (no Hilt): a single repository per process. */
object LibraryGraph {
    private const val VERIFY_TIMEOUT_MS = 15_000L

    @Volatile private var instance: LibraryRepository? = null
    @Volatile private var keys: TmdbKeyManager? = null
    @Volatile private var metaLanguage: MetadataLanguageSetting? = null
    @Volatile private var sourceStores: SourceStores? = null
    @Volatile private var backends: SourceBackends? = null

    // One transport and one rate limiter for the whole process: matching and key checks share the TMDb quota.
    private val transport by lazy { OkHttpTransport(HttpClients.okHttp) }
    private val limiter = RateLimiter(20)

    private class CachedApi(val credential: TmdbCredential, val language: String, val api: TmdbApi)

    private var lastApi: CachedApi? = null

    fun repository(context: Context): LibraryRepository =
        instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

    /** The TMDb key in use (the user's, else the test key of debug/profile builds). Call `load()` before first use. */
    fun tmdbKeys(context: Context): TmdbKeyManager =
        keys ?: synchronized(this) {
            keys ?: TmdbKeyManager(
                storage = TmdbKeyStore(context.applicationContext),
                buildKey = BuildConfig.TMDB_API_KEY,
                verifier = { credential ->
                    TmdbKeyRules.check(VERIFY_TIMEOUT_MS) { TmdbHttpApi(credential, transport, limiter).ping() }
                },
            ).also { keys = it }
        }

    /** The search for the right title of a wrong match: same key, language, transport and limiter as the matching. */
    fun titleSearch(context: Context): TitleSearch {
        val keys = tmdbKeys(context)
        val language = metadataLanguage(context)
        return TitleSearch(
            api = { keys.awaitLoaded().credential?.let { apiFor(it, language.effective()) } },
            clock = System::currentTimeMillis,
            currentYear = { Calendar.getInstance().get(Calendar.YEAR) },
        )
    }

    /** The stores of all sources (shared by the repository and the first read of the metadata language). */
    fun sourceStores(app: Context): SourceStores =
        sourceStores ?: synchronized(this) {
            sourceStores ?: SourceStores(File(app.filesDir, "library")).also { sourceStores = it }
        }

    /** The backends of the sources, shared by scanning and playback. */
    fun sourceBackends(context: Context): SourceBackends =
        backends ?: synchronized(this) {
            backends ?: SourceBackends(LocalBackend(context.applicationContext)).also { backends = it }
        }

    /**
     * The metadata language setting (same as the interface by default). Call `load()` before reading the saved choice.
     * "Same as the interface" follows the language the interface really shows (see [LanguagePrefs.effectiveLocale]).
     */
    fun metadataLanguage(context: Context): MetadataLanguageSetting =
        metaLanguage ?: synchronized(this) {
            val app = context.applicationContext
            metaLanguage ?: MetadataLanguageSetting(
                storage = MetadataLanguageStore(app),
                uiLocale = { LanguagePrefs.effectiveLocale(app) },
                // A library saved before the setting existed carries metadata without a language (always it-IT).
                hasLegacyLibrary = {
                    sourceStores(app).legacyLibrary.load()?.let { lib ->
                        lib.movies.any { it.meta != null && it.meta.metaLanguage == null } ||
                            lib.shows.any { it.meta != null && it.meta.metaLanguage == null }
                    } ?: false
                },
                initialProfile = { ActiveProfilePrefs.ownerOrDefault(app) },
                // Resolved at call time: ProfileGraph itself is built on this setting.
                legacyDataAlive = { ProfileGraph.session(app).legacyDataAlive() },
            ).also { metaLanguage = it }
        }

    /** The api for [credential] and [language], rebuilt only when either changes (the credential has no equals on purpose). */
    private fun apiFor(credential: TmdbCredential, language: String): TmdbApi = synchronized(this) {
        lastApi?.takeIf { it.credential === credential && it.language == language }?.api
            ?: TmdbHttpApi(credential, transport, limiter, language = language)
                .also { lastApi = CachedApi(credential, language, it) }
    }

    private fun create(app: Context): LibraryRepository {
        val stores = sourceStores(app)
        val keys = tmdbKeys(app)
        val language = metadataLanguage(app)
        val clock: () -> Long = System::currentTimeMillis
        // One enricher per source, each with that source's metadata caches.
        val enrichers = HashMap<String, MetadataEnricher>()
        val enrichersLock = Mutex()
        suspend fun enricherFor(sourceId: String): MetadataEnricher = enrichersLock.withLock {
            enrichers[sourceId] ?: MetadataEnricher(
                // Only used when apiForLanguage is absent; kept consistent with it anyway.
                apiProvider = { keys.awaitLoaded().credential?.let { apiFor(it, language.effective()) } },
                clock = clock,
                // The language is read at every run too: a change in Settings applies to the next run.
                languageProvider = { language.effective() },
                searchFallback = language::searchFallback,
                // The key is read at every run: waits for the stored key to load, then no key = NO_KEY, no calls.
                apiForLanguage = { lang -> keys.awaitLoaded().credential?.let { apiFor(it, lang) } },
                metaCache = stores.cacheFor(sourceId),
            ).also { enrichers[sourceId] = it }
        }
        return LibraryRepository(
            storeFor = stores::storeFor,
            accessFor = sourceBackends(app)::scanAccess,
            // The session is looked up at the first reading: here it would take SourceGraph's lock under this one.
            serverReaders = mapOf(
                ServerType.PLEX to PlexLibraryReader({ source, path, query, page ->
                    SourceGraph.plexSession(app).get(source, path, query, page)
                }),
                ServerType.JELLYFIN to JellyfinLibraryReader({ source, path, query ->
                    SourceGraph.jellyfinSession(app).request(source, path, query)
                }),
            ),
            enricherFor = ::enricherFor,
            fixesFor = stores::fixesFor,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            clock = clock,
            currentYear = { Calendar.getInstance().get(Calendar.YEAR) },
            // Only the build key is known here; FilmApp corrects it right after the stored key is loaded.
            initialTmdb = if (BuildConfig.TMDB_API_KEY.isBlank()) TmdbAvailability.NO_KEY else TmdbAvailability.AVAILABLE,
            // Debug only: after the first successful refresh it collects the real tree (FilmScan tag).
            afterFirstSuccess = null, // DebugListing.dump(server) is still available to collect the real listing (it floods the log buffer)
        )
    }
}
