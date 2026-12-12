package it.homecinema.tv.library

import android.content.Context
import it.homecinema.tv.BuildConfig
import it.homecinema.tv.data.net.HttpClients
import it.homecinema.tv.data.smb.DebugListing
import it.homecinema.tv.data.tmdb.TmdbKeyStore
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.scan.SmbRemoteLister
import it.homecinema.tv.library.store.JsonLibraryStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.library.tmdb.OkHttpTransport
import it.homecinema.tv.library.tmdb.RateLimiter
import it.homecinema.tv.library.tmdb.TmdbApi
import it.homecinema.tv.library.tmdb.TmdbCredential
import it.homecinema.tv.library.tmdb.TmdbHttpApi
import it.homecinema.tv.library.tmdb.TmdbKeyManager
import it.homecinema.tv.library.tmdb.TmdbKeyRules
import java.io.File
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual wiring (no Hilt): a single repository per process. */
object LibraryGraph {
    private const val VERIFY_TIMEOUT_MS = 15_000L

    @Volatile private var instance: LibraryRepository? = null
    @Volatile private var keys: TmdbKeyManager? = null

    // One transport and one rate limiter for the whole process: matching and key checks share the TMDb quota.
    private val transport by lazy { OkHttpTransport(HttpClients.okHttp) }
    private val limiter = RateLimiter(20)

    private var lastApi: Pair<TmdbCredential, TmdbApi>? = null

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

    /** The api for [credential], rebuilt only when the credential instance changes (it has no equals on purpose). */
    private fun apiFor(credential: TmdbCredential): TmdbApi = synchronized(this) {
        lastApi?.takeIf { it.first === credential }?.second
            ?: TmdbHttpApi(credential, transport, limiter).also { lastApi = credential to it }
    }

    private fun create(app: Context): LibraryRepository {
        val store = JsonLibraryStore(File(app.filesDir, "library/library.json"))
        val keys = tmdbKeys(app)
        val clock: () -> Long = System::currentTimeMillis
        return LibraryRepository(
            store = store,
            listerFor = { server -> SmbRemoteLister(server) },
            // The key is read at every run: waits for the stored key to load, then no key = NO_KEY, no calls.
            enricher = MetadataEnricher({ keys.awaitLoaded().credential?.let(::apiFor) }, clock),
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
