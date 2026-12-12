package it.homecinema.tv.data.smb

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class ReadAheadTest {
    private val executor = Executors.newFixedThreadPool(4)
    private val content = Random(7).nextBytes(100_003)

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    /** Simulates a server that answers with partial reads and at different times. */
    private fun shortReads(offset: Long, target: ByteArray, targetOffset: Int, count: Int): Int {
        if (offset >= content.size) return -1
        Thread.sleep(Random.nextLong(0, 2))
        val read = minOf(count, 1 + Random.nextInt(4096), content.size - offset.toInt())
        content.copyInto(target, targetOffset, offset.toInt(), offset.toInt() + read)
        return read
    }

    private fun drain(reader: ReadAhead): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(7000)
        while (true) {
            val offset = Random.nextInt(100)
            val read = reader.read(buffer, offset, 1 + Random.nextInt(6000))
            if (read == -1) return output.toByteArray()
            output.write(buffer, offset, read)
        }
    }

    @Test
    fun `delivers the whole file in order`() {
        for (parallel in 1..4) {
            val reader = ReadAhead(0, content.size.toLong(), 8192, parallel, executor, ::shortReads)
            assertArrayEquals(content, drain(reader))
        }
    }

    @Test
    fun `honours start and end`() {
        val reader = ReadAhead(12_345, 54_321, 5000, 3, executor, ::shortReads)
        assertArrayEquals(content.copyOfRange(12_345, 54_321), drain(reader))
    }

    @Test
    fun `empty range ends immediately`() {
        val reader = ReadAhead(10, 10, 5000, 3, executor, ::shortReads)
        assertEquals(-1, reader.read(ByteArray(10), 0, 10))
    }

    @Test
    fun `zero length read returns zero`() {
        val reader = ReadAhead(0, 10, 5000, 1, executor, ::shortReads)
        assertEquals(0, reader.read(ByteArray(10), 0, 0))
    }

    @Test
    fun `truncated file is an error`() {
        val reader = ReadAhead(0, content.size + 10L, 8192, 2, executor, ::shortReads)
        assertThrows(IOException::class.java) { drain(reader) }
    }

    @Test
    fun `fetch failures surface as IOException`() {
        val reader = ReadAhead(0, 100, 10, 2, executor, fetch = { _, _, _, _ -> error("boom") })
        assertThrows(IOException::class.java) { reader.read(ByteArray(10), 0, 10) }
    }

    // --- Ramp at open -------------------------------------------------------------------

    /** Server that always answers with all the bytes requested (to count the exact requests). */
    private fun fullReads(offset: Long, target: ByteArray, targetOffset: Int, count: Int): Int {
        val read = minOf(count, content.size - offset.toInt())
        if (read <= 0) return -1
        content.copyInto(target, targetOffset, offset.toInt(), offset.toInt() + read)
        return read
    }

    @Test
    fun `ramp delivers the whole file in order`() {
        for (parallel in 1..4) {
            val reader = ReadAhead(0, content.size.toLong(), 8192, parallel, executor, ::shortReads, initialChunkSize = 1000)
            assertArrayEquals(content, drain(reader))
        }
        val reader = ReadAhead(12_345, 54_321, 5000, 3, executor, ::shortReads, initialChunkSize = 700)
        assertArrayEquals(content.copyOfRange(12_345, 54_321), drain(reader))
    }

    @Test
    fun `ramp doubles chunk sizes up to chunkSize`() {
        val sizes = Collections.synchronizedList(ArrayList<Pair<Long, Int>>())
        val reader = ReadAhead(0, content.size.toLong(), 8000, 3, executor, fetch = { offset, target, targetOffset, count ->
            sizes += offset to count
            fullReads(offset, target, targetOffset, count)
        }, initialChunkSize = 1000)
        assertArrayEquals(content, drain(reader))
        val ordered = sizes.sortedBy { it.first }.map { it.second }
        assertEquals(listOf(1000, 2000, 4000), ordered.take(3))
        // Then full chunks; only the last one can be shorter.
        assertTrue(ordered.drop(3).dropLast(1).all { it == 8000 })
        assertEquals(content.size, ordered.sum())
    }

    @Test
    fun `only one request in flight during the ramp`() {
        // The ramp chunks (1000 + 2000 + 4000 = the first 7000 bytes) start one at a time; the 4000
        // chunk may overlap with the first full chunks that follow it.
        val rampInFlight = AtomicInteger()
        val maxRamp = AtomicInteger()
        val reader = ReadAhead(0, content.size.toLong(), 8000, 3, executor, fetch = { offset, target, targetOffset, count ->
            val ramp = offset < 7000
            if (ramp) maxRamp.accumulateAndGet(rampInFlight.incrementAndGet()) { a, b -> maxOf(a, b) }
            Thread.sleep(2)
            if (ramp) rampInFlight.decrementAndGet()
            fullReads(offset, target, targetOffset, count)
        }, initialChunkSize = 1000)
        assertArrayEquals(content, drain(reader))
        assertEquals(1, maxRamp.get())
    }

    @Test
    fun `unused bytes count requested but undelivered data`() {
        val started = CountDownLatch(1)
        val reader = ReadAhead(0, content.size.toLong(), 8000, 3, executor, fetch = { offset, target, targetOffset, count ->
            started.countDown()
            fullReads(offset, target, targetOffset, count)
        }, initialChunkSize = 1000)
        assertEquals(10, reader.read(ByteArray(10), 0, 10))
        assertTrue(started.await(1, TimeUnit.SECONDS))
        // After the first chunk (1000) the ramp has requested another one (2000): 2990 bytes undelivered.
        assertEquals(1000L + 2000L - 10L, reader.unusedBytes())
        drain(reader)
        assertEquals(0L, reader.unusedBytes())
        reader.cancel()
        assertEquals(0L, reader.unusedBytes())
    }

    @Test
    fun `no ramp by default`() {
        val sizes = Collections.synchronizedList(ArrayList<Int>())
        val reader = ReadAhead(0, 30_000, 8000, 3, executor, fetch = { offset, target, targetOffset, count ->
            sizes += count
            fullReads(offset, target, targetOffset, count)
        })
        drain(reader)
        assertEquals(listOf(8000, 8000, 8000, 6000), sizes.sorted().reversed())
    }
}
