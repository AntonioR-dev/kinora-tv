package it.homecinema.tv.segments

import android.content.Context
import it.homecinema.tv.data.net.HttpClients
import it.homecinema.tv.library.tmdb.OkHttpTransport
import java.io.File

/** Manual wiring (no Hilt): a single skip-segment client per process. */
object SegmentsGraph {
    @Volatile private var instance: TheIntroDbClient? = null

    private fun cache(context: Context) =
        SegmentCache(File(context.applicationContext.filesDir, "segments/cache.json"))

    /** Deletes the cached segment answers (no-op if there are none). Call when the online lookup is turned off. */
    suspend fun clearCache(context: Context) {
        val live = instance
        if (live != null) live.clearCache() else cache(context).clear()
    }

    fun client(context: Context): TheIntroDbClient =
        instance ?: synchronized(this) {
            instance ?: TheIntroDbClient(
                transport = OkHttpTransport(HttpClients.okHttp),
                cache = cache(context),
                clock = System::currentTimeMillis,
            ).also { instance = it }
        }
}
