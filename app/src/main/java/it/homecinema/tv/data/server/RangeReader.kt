package it.homecinema.tv.data.server

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking

/** A failed read of a file of a server. It says why and nothing else: the player logs these. */
class RangeReadException(val reason: Reason) : IOException() {
    enum class Reason { NETWORK, UNAUTHORIZED, GONE, OUT_OF_RANGE, OTHER }
}

/** The answer to a request for a range of a file. [close] drops what is left of it, [cancel] works from any thread. */
class RangeStream(
    val code: Int,
    val contentRange: String?,
    /** -1 if the server does not say. */
    val contentLength: Long,
    val input: InputStream,
    private val onCancel: () -> Unit,
    private val onClose: () -> Unit,
) : Closeable {
    fun cancel() = onCancel()

    override fun close() = onClose()
}

/** What a [RangeReader] needs from the server that has its file. One per reader. */
interface RangeServer {
    /** Asks for [length] bytes of the file from [position], or, if negative, all of them. */
    suspend fun open(position: Long, length: Long): RangeStream

    /** The connection broke while reading: the next request makes a new one. */
    fun drop()

    /** Looks again for a file the server says it does not have; false if it is gone. */
    suspend fun findAgain(): Boolean

    /** What a failure of [open] or [findAgain] means. */
    fun reasonOf(error: IOException): RangeReadException.Reason
}

/**
 * Reads one file of a server by ranges. Blocking: for loader and IO threads, which may be interrupted (an
 * [InterruptedIOException], not a failure). If the file is no longer known it is looked for once more.
 */
class RangeReader(private val server: RangeServer) : Closeable {
    @Volatile private var current: RangeStream? = null
    @Volatile private var closed = false

    /** True while the last request or read found no server. */
    @Volatile var serverLost = false
        private set

    /** An open range of the file. [length] is the number of bytes it will give, -1 if unknown. */
    inner class Range internal constructor(private val stream: RangeStream?, val length: Long) : Closeable {
        private var remaining = length

        /** -1 at the end. */
        fun read(buffer: ByteArray, offset: Int, count: Int): Int {
            if (stream == null || remaining == 0L) return -1
            val wanted = if (remaining < 0) count else minOf(count.toLong(), remaining).toInt()
            val read = try {
                stream.input.read(buffer, offset, wanted)
            } catch (e: IOException) {
                if (interrupted(e)) throw InterruptedIOException()
                broken()
            } catch (e: RuntimeException) {
                broken()
            }
            if (read < 0) {
                if (remaining > 0) broken() // cut before its end
                return -1
            }
            if (remaining > 0) remaining -= read
            return read
        }

        private fun broken(): Nothing {
            if (!closed) {
                serverLost = true
                server.drop()
            }
            throw RangeReadException(RangeReadException.Reason.NETWORK)
        }

        override fun close() {
            stream?.close()
        }
    }

    /** From [position], [length] bytes or, if negative, to the end. */
    fun open(position: Long, length: Long): Range {
        var stream = request(position, length)
        if (stream.code == 404) {
            stream.close()
            if (!ask { server.findAgain() }) throw RangeReadException(RangeReadException.Reason.GONE)
            stream = request(position, length)
        }
        current = stream
        if (closed) {
            stream.close()
            throw RangeReadException(RangeReadException.Reason.OTHER)
        }
        return try {
            rangeOf(stream, position, length)
        } catch (e: RangeReadException) {
            stream.close()
            throw e
        }
    }

    private fun rangeOf(stream: RangeStream, position: Long, length: Long): Range {
        val available = when (stream.code) {
            206 -> {
                val match = stream.contentRange?.let { CONTENT_RANGE.matchEntire(it) }
                val first = match?.groupValues?.get(1)?.toLongOrNull()
                val last = match?.groupValues?.get(2)?.toLongOrNull()
                if (first != position || last == null || last < position) fail(RangeReadException.Reason.OTHER)
                last - position + 1
            }
            // The whole file: right only if it was asked from its start.
            200 -> if (position == 0L) stream.contentLength else fail(RangeReadException.Reason.OTHER)
            416 -> {
                val size = stream.contentRange?.substringAfterLast('/')?.toLongOrNull()
                if (size != position) fail(RangeReadException.Reason.OUT_OF_RANGE)
                stream.close()
                return Range(null, 0)
            }
            404 -> fail(RangeReadException.Reason.GONE)
            else -> fail(RangeReadException.Reason.OTHER)
        }
        val wanted = when {
            length < 0 -> available
            available < 0 -> length
            else -> minOf(length, available)
        }
        return Range(stream, wanted)
    }

    private fun request(position: Long, length: Long): RangeStream {
        if (closed) fail(RangeReadException.Reason.OTHER)
        val stream = ask { server.open(position, length) }
        serverLost = false
        return stream
    }

    private fun <T> ask(block: suspend () -> T): T = try {
        runBlocking { block() }
    } catch (e: InterruptedException) {
        throw InterruptedIOException()
    } catch (e: IOException) {
        val reason = server.reasonOf(e)
        if (reason == RangeReadException.Reason.NETWORK) serverLost = true
        fail(reason)
    }

    /** OkHttp reports an interrupted thread this way; a timeout, which is a failure, is a subclass. */
    private fun interrupted(e: IOException) = e is InterruptedIOException && e !is SocketTimeoutException

    private fun fail(reason: RangeReadException.Reason): Nothing = throw RangeReadException(reason)

    /** [length] bytes from [offset], or fewer at the end of the file. */
    fun readFully(offset: Long, length: Int): ByteArray {
        val buffer = ByteArray(length)
        var total = 0
        if (length > 0) {
            open(offset, length.toLong()).use { range ->
                while (total < length) {
                    val read = range.read(buffer, total, length - total)
                    if (read <= 0) break
                    total += read
                }
            }
        }
        return if (total == length) buffer else buffer.copyOf(total)
    }

    /** From any thread: ends the request in progress and refuses later ones. */
    override fun close() {
        closed = true
        current?.cancel()
    }

    override fun toString() = "RangeReader"

    private companion object {
        val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(?:\d+|\*)""")
    }
}
