package it.homecinema.tv.user

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual wiring (no Hilt): a single user-state repository per process. It must be started with `start()`. */
object UserGraph {
    @Volatile private var instance: UserStateRepository? = null

    fun repository(context: Context): UserStateRepository =
        instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

    private fun create(app: Context): UserStateRepository =
        UserStateRepository(
            store = JsonUserStateStore(JsonUserStateStore.fileFor(app.filesDir)),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        )
}
