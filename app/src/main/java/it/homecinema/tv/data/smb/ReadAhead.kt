package it.homecinema.tv.data.smb

import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/**
 * Sequential read with read-ahead: keeps up to [parallel] chunks requested
 * in advance and delivers them in file order.
 *
 * [fetch] may return fewer bytes than requested. Use it from a single thread only.
 */
class ReadAhead(
    start: Long,
    private val end: Long,
    private val chunkSize: Int,
    private val parallel: Int,
    private val executor: ExecutorService,
    private val fetch: (fileOffset: Long, target: ByteArray, targetOffset: Int, count: Int) -> Int,
    /** Called when a chunk makes the reader wait more than [SLOW_CHUNK_MS] (for measurements only). */
    private val onSlowChunk: ((waitMs: Long) -> Unit)? = null,
    /**
     * First chunk after opening. Chunks double (one at a time) up to [chunkSize]; from there
     * [parallel] stay in flight. Many opens read only a few KB (header, index at the end of the file):
     * this way they do not leave megabytes requested and useless on the shared connection. Equal to
     * [chunkSize] = no ramp.
     */
    private val initialChunkSize: Int = chunkSize,
) {
    init {
        require(chunkSize > 0 && parallel > 0)
        require(initialChunkSize in 1..chunkSize)
        require(start in 0..end)
    }

    private var issued = 0
    private var requestedBytes = 0L
    private var deliveredBytes = 0L

    /** Bytes requested from the server and never delivered to the reader (for measurements only; [cancel] does not reset them). */
    fun unusedBytes(): Long = requestedBytes - deliveredBytes

    private val pending = ArrayDeque<Future<ByteArray>>()
    private var nextOffset = start
    private var current = ByteArray(0)
    private var currentPosition = 0

    /** Returns the bytes copied, or -1 when [end] has been reached. */
    fun read(target: ByteArray, offset: Int, count: Int): Int {
        if (count == 0) return 0
        if (currentPosition == current.size) {
            schedule()
            val next = pending.removeFirstOrNull() ?: return -1
            val waitStart = System.nanoTime()
            current = await(next)
            val waitMs = (System.nanoTime() - waitStart) / 1_000_000
            if (waitMs >= SLOW_CHUNK_MS) onSlowChunk?.invoke(waitMs)
            currentPosition = 0
            schedule()
        }
        val copied = minOf(count, current.size - currentPosition)
        current.copyInto(target, offset, currentPosition, currentPosition + copied)
        currentPosition += copied
        deliveredBytes += copied
        return copied
    }

    /** Cancels requests that have not started yet; those in progress finish on their own. */
    fun cancel() {
        pending.forEach { it.cancel(false) }
        pending.clear()
        current = ByteArray(0)
        currentPosition = 0
    }

    private fun schedule() {
        while (nextOffset < end) {
            val chunk = nextChunkSize()
            // During the ramp one request at a time; at steady state [parallel].
            val limit = if (chunk >= chunkSize) parallel else 1
            if (pending.size >= limit) break
            val from = nextOffset
            val size = minOf(chunk.toLong(), end - from).toInt()
            nextOffset += size
            issued++
            requestedBytes += size
            pending.addLast(executor.submit(Callable { fill(from, size) }))
        }
    }

    private fun nextChunkSize(): Int =
        (initialChunkSize.toLong() shl minOf(issued, 20)).coerceAtMost(chunkSize.toLong()).toInt()

    private fun fill(from: Long, size: Int): ByteArray {
        val data = ByteArray(size)
        var done = 0
        while (done < size) {
            val read = fetch(from + done, data, done, size - done)
            if (read <= 0) throw EOFException("File shorter than expected")
            done += read
        }
        return data
    }

    private fun await(future: Future<ByteArray>): ByteArray = try {
        future.get()
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw InterruptedIOException()
    } catch (e: ExecutionException) {
        throw e.cause as? IOException ?: IOException("SMB read failed", e.cause)
    }

    private companion object {
        const val SLOW_CHUNK_MS = 400L
    }
}
