@file:OptIn(UnstableApi::class)

package it.homecinema.tv.source

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import it.homecinema.tv.data.plex.PlexFileReader
import it.homecinema.tv.data.plex.PlexReadException
import java.io.InterruptedIOException

/**
 * Lets ExoPlayer read a file of a Plex server. The address is not in the [DataSpec], and failures carry a code
 * only, with no message and no cause: ExoPlayer logs them.
 */
class PlexDataSource(private val reader: PlexFileReader) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var range: PlexFileReader.Range? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val found = coded { reader.open(dataSpec.position, dataSpec.length) } // C.LENGTH_UNSET is negative
        range = found
        opened = true
        transferStarted(dataSpec)
        return found.length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val read = coded { checkNotNull(range).read(buffer, offset, length) }
        if (read < 0) return C.RESULT_END_OF_INPUT
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        range?.close()
        range = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private inline fun <T> coded(block: () -> T): T = try {
        block()
    } catch (e: InterruptedIOException) {
        throw e
    } catch (e: PlexReadException) {
        throw DataSourceException(
            when (e.reason) {
                PlexReadException.Reason.NETWORK -> PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                PlexReadException.Reason.UNAUTHORIZED -> PlaybackException.ERROR_CODE_IO_NO_PERMISSION
                PlexReadException.Reason.GONE -> PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
                PlexReadException.Reason.OUT_OF_RANGE -> PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                PlexReadException.Reason.OTHER -> PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            },
        )
    } catch (e: Exception) {
        throw DataSourceException(PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
    }
}
