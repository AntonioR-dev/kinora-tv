package it.homecinema.tv.source

import android.content.Context
import it.homecinema.tv.data.KeystoreSecretBox
import it.homecinema.tv.data.plex.PlexAccountStore
import it.homecinema.tv.data.smb.SmbStore
import it.homecinema.tv.library.LibraryGraph
import it.homecinema.tv.profile.ActiveProfilePrefs
import it.homecinema.tv.profile.GuestMode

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
            plexAccounts = object : PlexAccounts {
                private val saved = plexAccounts(app)
                override suspend fun retain(accountIds: Set<String>) = saved.retain(accountIds)
                override suspend fun remove(accountId: String) = saved.remove(accountId)
                override suspend fun removeServer(accountId: String, machineId: String) =
                    saved.removeServer(accountId, machineId)
            },
        )
    }
}
