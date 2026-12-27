package it.homecinema.tv.source

import android.content.Context
import android.os.Build
import it.homecinema.tv.data.KeystoreSecretBox
import it.homecinema.tv.data.jellyfin.JellyfinAccountStore
import it.homecinema.tv.data.jellyfin.JellyfinAuth
import it.homecinema.tv.data.jellyfin.JellyfinDiscovery
import it.homecinema.tv.data.jellyfin.JellyfinHttp
import it.homecinema.tv.data.jellyfin.JellyfinSession
import it.homecinema.tv.data.plex.PlexAccountStore
import it.homecinema.tv.data.plex.PlexAuth
import it.homecinema.tv.data.plex.PlexHttp
import it.homecinema.tv.data.plex.PlexServerSink
import it.homecinema.tv.data.plex.PlexSessionSink
import it.homecinema.tv.data.plex.PlexSession
import it.homecinema.tv.data.server.PlaybackReporter
import it.homecinema.tv.data.server.ReportState
import it.homecinema.tv.data.server.ServerReportSink
import it.homecinema.tv.data.smb.SmbStore
import it.homecinema.tv.library.LibraryGraph
import it.homecinema.tv.profile.ActiveProfilePrefs
import it.homecinema.tv.profile.GuestMode
import it.homecinema.tv.ui.settings.PlexReportPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual wiring (no Hilt): a single source repository per process. */
object SourceGraph {
    @Volatile private var instance: SourceRepository? = null

    @Volatile private var accounts: PlexAccountStore? = null

    /** The signed-in Plex accounts; the store must be one per process. */
    fun plexAccounts(context: Context): PlexAccountStore =
        accounts ?: synchronized(this) {
            accounts ?: PlexAccountStore(
                PlexAccountStore.fileFor(context.applicationContext.filesDir),
                KeystoreSecretBox(),
            ).also { accounts = it }
        }

    private val http by lazy { PlexHttp() }
    private val auth by lazy { PlexAuth(http) }

    fun plexHttp(): PlexHttp = http

    fun plexAuth(): PlexAuth = auth

    @Volatile private var session: PlexSession? = null

    /** The connections to the Plex servers, shared by everything that reads from them. */
    fun plexSession(context: Context): PlexSession =
        session ?: synchronized(this) {
            session ?: PlexSession(http, auth, plexAccounts(context)).also { session = it }
        }

    private val jellyfinHttp by lazy { JellyfinHttp() }
    private val jellyfinAuth by lazy { JellyfinAuth(jellyfinHttp) }

    fun jellyfinAuth(): JellyfinAuth = jellyfinAuth

    fun jellyfinHttp(): JellyfinHttp = jellyfinHttp

    /** Looks for Jellyfin servers on the home network. */
    fun jellyfinDiscovery(): JellyfinDiscovery = JellyfinDiscovery(jellyfinHttp)

    @Volatile private var jellyfinAccounts: JellyfinAccountStore? = null

    /** The signed-in Jellyfin accounts; the store must be one per process. */
    fun jellyfinAccounts(context: Context): JellyfinAccountStore =
        jellyfinAccounts ?: synchronized(this) {
            jellyfinAccounts ?: JellyfinAccountStore(
                JellyfinAccountStore.fileFor(context.applicationContext.filesDir),
                KeystoreSecretBox(),
            ).also { jellyfinAccounts = it }
        }

    @Volatile private var jellyfinSession: JellyfinSession? = null

    /** The connections to the Jellyfin servers, shared by everything that reads from them. */
    fun jellyfinSession(context: Context): JellyfinSession =
        jellyfinSession ?: synchronized(this) {
            jellyfinSession ?: JellyfinSession(jellyfinHttp, jellyfinAuth, jellyfinAccounts(context), ::deviceName)
                .also { jellyfinSession = it }
        }

    @Volatile private var jellyfinCleaner: JellyfinAccountCleaner? = null

    fun jellyfinCleaner(context: Context): JellyfinAccountCleaner =
        jellyfinCleaner ?: synchronized(this) {
            jellyfinCleaner ?: JellyfinAccountCleaner(
                jellyfinAccounts(context),
                session = { jellyfinSession(context.applicationContext) },
                logout = { jellyfinAuth.logout(it, deviceName()) },
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            ).also { jellyfinCleaner = it }
        }

    /** For what must end even after the screen that asked for it is gone. */
    val background: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** How a Jellyfin server names this installation. */
    fun deviceName(): String = Build.MODEL.orEmpty()

    /** Jellyfin servers are not told what is played yet. */
    private val noReports = object : ServerReportSink {
        override fun itemKeyOf(path: String): String? = null
        override suspend fun progress(
            source: ServerSource,
            itemKey: String,
            sessionId: String,
            state: ReportState,
            positionMs: Long,
            durationMs: Long,
        ): Int = 200
        override suspend fun mark(source: ServerSource, itemKey: String, watched: Boolean): Int = 200
        override fun isRefusal(error: Exception): Boolean = false
    }

    @Volatile private var reporter: PlaybackReporter? = null

    /**
     * What tells the servers what is watched. It outlives the screens: the end of a playback is sent after its
     * player is gone.
     */
    fun reporter(context: Context): PlaybackReporter =
        reporter ?: synchronized(this) {
            reporter ?: context.applicationContext.let { app ->
                val plex = PlexServerSink(PlexSessionSink { plexSession(app) })
                PlaybackReporter(
                    sinkFor = { source -> when (source) {
                        is PlexSource -> plex
                        is JellyfinSource -> noReports
                    } },
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    enabled = { sourceId, profileId -> PlexReportPrefs.get(app, sourceId, profileId) == true },
                )
            }.also { reporter = it }
        }

    fun repository(context: Context): SourceRepository =
        instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

    private fun create(app: Context): SourceRepository {
        val stores = LibraryGraph.sourceStores(app)
        return SourceRepository(
            store = JsonSourceStore(JsonSourceStore.fileFor(app.filesDir)),
            legacy = SmbStore(app),
            choices = SourcePrefs.choices(app),
            box = KeystoreSecretBox(),
            isLegacy = stores::isLegacy,
            sweep = stores::sweep,
            profile = { ActiveProfilePrefs.ownerOrDefault(app) },
            isGuest = { GuestMode.active },
            accounts = mapOf(
                ServerType.PLEX to plexCleaner(app),
                ServerType.JELLYFIN to jellyfinCleaner(app),
            ),
        )
    }

    private fun plexCleaner(app: Context): ServerAccounts = object : ServerAccounts {
        private val saved = plexAccounts(app)
        override suspend fun retain(accountIds: Set<String>) =
            plexSession(app).forgetting { saved.retain(accountIds) }
        override suspend fun remove(accountId: String) =
            plexSession(app).forgetting { saved.remove(accountId) }
        override suspend fun removeServer(accountId: String, serverId: String) =
            plexSession(app).forgetting { saved.removeServer(accountId, serverId) }
    }
}
