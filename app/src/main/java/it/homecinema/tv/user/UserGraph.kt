package it.homecinema.tv.user

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual wiring (no Hilt): one user-state repository per profile per process. It must be started with `start()`. */
object UserGraph {
    @Volatile private var cache: UserRepositoryCache? = null

    fun repositoryFor(context: Context, profileId: String): UserStateRepository =
        cache(context.applicationContext).get(profileId)

    /** One scope for every guest: it only ever holds the work in progress, not one job per entry. */
    internal val guestScope = newScope()

    /** A new in-memory repository at every call: what a guest does is never saved. */
    fun guest(): UserStateRepository =
        UserStateRepository(GuestUserStateStore(), guestScope, profileId = GuestUserStateStore.PROFILE_ID)

    /** For a deleted profile: when this returns, nothing writes its state file any more. */
    suspend fun forget(profileId: String) {
        cache?.forget(profileId)?.close()
    }

    private fun cache(app: Context): UserRepositoryCache =
        cache ?: synchronized(this) {
            cache ?: UserRepositoryCache { id ->
                UserStateRepository(
                    store = JsonUserStateStore(JsonUserStateStore.fileFor(app.filesDir, id)),
                    scope = newScope(),
                    profileId = id,
                )
            }.also { cache = it }
        }

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
