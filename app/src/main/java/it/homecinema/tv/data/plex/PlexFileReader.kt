package it.homecinema.tv.data.plex

import it.homecinema.tv.source.PlexSource
import java.io.Closeable
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking

/** A failed read of a file of a server. It says why and nothing else: the player logs these. */
class PlexReadException(val reason: Reason) : IOException() {
    enum class Reason { NETWORK, UNAUTHORIZED, GONE, OUT_OF_RANGE, OTHER }
}

/**
 * Reads one file of a server by ranges. Blocking: for loader and IO threads, which may be interrupted (an
 * [InterruptedIOException], not a failure). If the key is no longer known it is asked once with [findAgain].
 */
class PlexFileReader(
    private val session: PlexSession,
    private val source: PlexSource,
    partKey: String,
    private val findAgain: suspend () -> String?,
) : Closeable {
    @Volatile private var key = partKey
    @Volatile private var current: PlexStream? = null
    @Volatile private var closed = false

    /** True while the last request or read found no server. */
    @Volatile var serverLost = false
        private set

    /** An open range of the file. [length] is the number of bytes it will give, -1 if unknown. */
    inner class Range internal constructor(private val stream: PlexStream?, val length: Long) : Closeable {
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
                session.drop(source)
            }
            throw PlexReadException(PlexReadException.Reason.NETWORK)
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
            val found = ask { findAgain() } ?: throw PlexReadException(PlexReadException.Reason.GONE)
            key = found
            stream = request(position, length)
        }
        current = stream
        if (closed) {
            stream.close()
            throw PlexReadException(PlexReadException.Reason.OTHER)
        }
        return try {
            rangeOf(stream, position, length)
        } catch (e: PlexReadException) {
            stream.close()
            throw e
        }
    }

    private fun rangeOf(stream: PlexStream, position: Long, length: Long): Range {
        val available = when (stream.code) {
            206 -> {
                val match = stream.contentRange?.let { CONTENT_RANGE.matchEntire(it) }
                val first = match?.groupValues?.get(1)?.toLongOrNull()
                val last = match?.groupValues?.get(2)?.toLongOrNull()
                if (first != position || last == null || last < position) fail(PlexReadException.Reason.OTHER)
                last - position + 1
            }
            // The whole file: right only if it was asked from its start.
            200 -> if (position == 0L) stream.contentLength else fail(PlexReadException.Reason.OTHER)
            416 -> {
                val size = stream.contentRange?.substringAfterLast('/')?.toLongOrNull()
                if (size != position) fail(PlexReadException.Reason.OUT_OF_RANGE)
                stream.close()
                return Range(null, 0)
            }
            404 -> fail(PlexReadException.Reason.GONE)
            else -> fail(PlexReadException.Reason.OTHER)
        }
        val wanted = when {
            length < 0 -> available
            available < 0 -> length
            else -> minOf(length, available)
        }
        return Range(stream, wanted)
    }

    private fun request(position: Long, length: Long): PlexStream {
        if (closed) fail(PlexReadException.Reason.OTHER)
        val stream = ask { session.stream(source, key, position, length) }
        serverLost = false
        return stream
    }

    private fun <T> ask(block: suspend () -> T): T = try {
        runBlocking { block() }
    } catch (e: InterruptedException) {
        throw InterruptedIOException()
    } catch (e: PlexException) {
        when (e.kind) {
            PlexException.Kind.NETWORK, PlexException.Kind.NO_SERVER -> {
                serverLost = true
                fail(PlexReadException.Reason.NETWORK)
            }
            PlexException.Kind.UNAUTHORIZED, PlexException.Kind.RENEWAL_FAILED ->
                fail(PlexReadException.Reason.UNAUTHORIZED)
            else -> fail(PlexReadException.Reason.OTHER)
        }
    } catch (e: IOException) { // the accounts file
        fail(PlexReadException.Reason.OTHER)
    }

    /** OkHttp reports an interrupted thread this way; a timeout, which is a failure, is a subclass. */
    private fun interrupted(e: IOException) = e is InterruptedIOException && e !is SocketTimeoutException

    private fun fail(reason: PlexReadException.Reason): Nothing = throw PlexReadException(reason)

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

    override fun toString() = "PlexFileReader"

    private companion object {
        val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(?:\d+|\*)""")
    }
}
