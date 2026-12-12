@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.player

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn as AndroidOptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.ReadTuning
import it.homecinema.tv.data.smb.SmbDataSource
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.ui.components.ScreenScaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.coroutineContext

private const val SAMPLE_BYTES = 96L * 1024 * 1024
private const val MAX_SECONDS_PER_RUN = 25

private val runs = listOf(
    ReadTuning(chunkSize = 1024 * 1024, parallel = 1),
    ReadTuning(chunkSize = 1024 * 1024, parallel = 3),
    ReadTuning(chunkSize = 4 * 1024 * 1024, parallel = 2),
)

/** Measures reading through the same path the player uses. */
@Composable
fun SpeedTestScreen(server: SmbServer, path: String, fileSize: Long) {
    val lines = remember { mutableStateListOf<String>() }
    val failed = stringResource(R.string.error_generic)
    val done = stringResource(R.string.speed_done)

    LaunchedEffect(path) {
        val uri = SmbDataSource.uriFor(server, path)
        try {
            runs.forEachIndexed { index, tuning ->
                // Different regions of the file, when it is large enough, so the same data is not read again.
                val start = (index * SAMPLE_BYTES).takeIf { it + SAMPLE_BYTES <= fileSize } ?: 0L
                val result = withContext(Dispatchers.IO) {
                    measure(server, uri, tuning, start, minOf(SAMPLE_BYTES, fileSize - start))
                }
                Log.i("FilmPerf", result)
                lines += result
            }
            lines += done
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FilmPerf", "speed failed", e)
            lines += failed
        }
    }

    ScreenScaffold(stringResource(R.string.speed_test)) {
        if (lines.isEmpty()) Line(stringResource(R.string.speed_running))
        lines.forEach { Line(it) }
    }
}

@Composable
private fun Line(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onBackground)
}

@AndroidOptIn(UnstableApi::class)
private suspend fun measure(
    server: SmbServer,
    uri: Uri,
    tuning: ReadTuning,
    start: Long,
    length: Long,
): String {
    val source = SmbDataSource(server, tuning)
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    val elapsed: Long
    try {
        source.open(DataSpec.Builder().setUri(uri).setPosition(start).setLength(length).build())
        val begin = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - begin < MAX_SECONDS_PER_RUN * 1000L) {
            coroutineContext.ensureActive()
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            total += read
        }
        elapsed = SystemClock.elapsedRealtime() - begin
    } finally {
        source.close()
    }
    val seconds = elapsed.coerceAtLeast(1) / 1000.0
    val megabytes = total / 1_000_000.0
    return String.format(
        Locale.getDefault(),
        "block %d MB × %d: %.1f MB/s (%.0f Mbps), %.0f MB in %.1f s",
        tuning.chunkSize / (1024 * 1024),
        tuning.parallel,
        megabytes / seconds,
        megabytes * 8 / seconds,
        megabytes,
        seconds,
    )
}
