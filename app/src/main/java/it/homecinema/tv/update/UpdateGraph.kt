package it.homecinema.tv.update

import android.content.Context
import it.homecinema.tv.BuildConfig
import it.homecinema.tv.data.net.HttpClients
import it.homecinema.tv.library.tmdb.OkHttpTransport
import it.homecinema.tv.ui.settings.UiPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual wiring, like the other graphs: a single update checker per process, on the main thread. */
object UpdateGraph {
    @Volatile private var instance: UpdateChecker? = null

    fun checker(context: Context): UpdateChecker =
        instance ?: synchronized(this) {
            instance ?: UpdateChecker(
                client = UpdateClient(OkHttpTransport(HttpClients.okHttp)),
                store = UiPrefs.updateStore(context.applicationContext),
                installed = BuildConfig.VERSION_NAME,
                clock = System::currentTimeMillis,
                // Not the scope of a screen: a check goes on after leaving it.
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            ).also { instance = it }
        }
}
