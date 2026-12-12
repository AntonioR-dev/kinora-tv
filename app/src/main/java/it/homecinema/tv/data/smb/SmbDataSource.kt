package it.homecinema.tv.data.smb

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.hierynomus.msfscc.fileinformation.FileStandardInformation
import com.hierynomus.smbj.share.File
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Chunk size and number of requests issued ahead. */
data class ReadTuning(val chunkSize: Int, val parallel: Int, val initialChunkSize: Int = chunkSize) {
    companion object {
        // 1 MB × 3 measured in F1; ramp starting at 128 KB for short opens (plan in docs/BUFFERING_PLAN.md).
        val DEFAULT = ReadTuning(chunkSize = 1024 * 1024, parallel = 3, initialChunkSize = 128 * 1024)
    }
}

/** Lets ExoPlayer read a file from an SMB share. */
@OptIn(UnstableApi::class)
class SmbDataSource(
    private val server: SmbServer,
    private val tuning: ReadTuning,
) : BaseDataSource(true) {

    private var uri: Uri? = null
    private var file: File? = null
    private var reader: ReadAhead? = null
    private var executor: ExecutorService? = null
    private var remaining = 0L
    private var opened = false
    private var openPosition = 0L

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val openStart = SystemClock.elapsedRealtime()
        openPosition = dataSpec.position
        transferInitializing(dataSpec)
        try {
            val handle = SmbManager.openFile(server, pathOf(dataSpec.uri))
            file = handle
            SmbManager.fileOpened()
            val size = handle.getFileInformation(FileStandardInformation::class.java).endOfFile
            if (dataSpec.position > size) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            val available = size - dataSpec.position
            remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                available
            } else {
                minOf(dataSpec.length, available)
            }
            val pool = Executors.newFixedThreadPool(tuning.parallel)
            executor = pool
            reader = ReadAhead(
                start = dataSpec.position,
                end = dataSpec.position + remaining,
                chunkSize = tuning.chunkSize,
                parallel = tuning.parallel,
                executor = pool,
                fetch = { fileOffset, target, targetOffset, count ->
                    handle.read(target, fileOffset, targetOffset, count).also { SmbManager.noteActivity() }
                },
                onSlowChunk = { waitMs -> Log.i(PERF_TAG, "smb chunk wait ms=$waitMs") },
                initialChunkSize = tuning.initialChunkSize,
            )
        } catch (e: IOException) {
            throw e
        } catch (e: RuntimeException) {
            throw IOException("SMB open failed", e)
        }
        opened = true
        Log.i(PERF_TAG, "smb open pos=${dataSpec.position} len=$remaining ms=${SystemClock.elapsedRealtime() - openStart}")
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val wanted = minOf(length.toLong(), remaining).toInt()
        val read = checkNotNull(reader).read(buffer, offset, wanted)
        if (read == -1) return C.RESULT_END_OF_INPUT
        remaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        val closeStart = SystemClock.elapsedRealtime()
        val unused = reader?.unusedBytes() ?: 0L
        reader?.cancel()
        reader = null
        executor?.let {
            // Without interrupting: the request in progress is allowed to finish before closing.
            it.shutdown()
            runCatching { it.awaitTermination(2, TimeUnit.SECONDS) }
        }
        executor = null
        file?.let {
            SmbManager.fileClosed()
            it.closeSilently()
        }
        file = null
        if (opened) {
            opened = false
            Log.i(
                PERF_TAG,
                "smb close pos=$openPosition unused=${unused / 1024}KB ms=${SystemClock.elapsedRealtime() - closeStart}",
            )
            transferEnded()
        }
    }

    class Factory(
        private val server: SmbServer,
        private val tuning: ReadTuning = ReadTuning.DEFAULT,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = SmbDataSource(server, tuning)
    }

    companion object {
        private const val PERF_TAG = "FilmPerf"

        /** smb://host/share/folder/file */
        fun uriFor(server: SmbServer, path: String): Uri {
            val builder = Uri.Builder().scheme("smb").authority(server.host).appendPath(server.share)
            path.split('\\').forEach { builder.appendPath(it) }
            return builder.build()
        }

        private fun pathOf(uri: Uri): String = uri.pathSegments.drop(1).joinToString("\\")
    }
}
