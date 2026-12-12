package it.homecinema.tv.segments

import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SegmentCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ranges = listOf(SkipRange(SkipKind.INTRO, 1000, 50000), SkipRange(SkipKind.RECAP, 0, 900))
    private fun file() = File(tmp.root, "segments/cache.json")

    @Test fun roundTripIncludingNegative() = runTest {
        val c = SegmentCache(file())
        c.put("a", ranges, 10)
        c.put("b", emptyList(), 10)
        assertEquals(ranges, c.get("a", 11)?.ranges)
        assertEquals(emptyList<SkipRange>(), c.get("b", 11)?.ranges)
        assertNull(c.get("missing", 11))
    }

    @Test fun corruptFileIsEmptyAndRecovers() = runTest {
        file().apply { parentFile!!.mkdirs(); writeText("{not json") }
        val c = SegmentCache(file())
        assertNull(c.get("a", 1))
        c.put("a", ranges, 1)
        assertEquals(ranges, SegmentCache(file()).get("a", 2)?.ranges)
    }

    @Test fun persistsAcrossInstances() = runTest {
        SegmentCache(file()).put("a", ranges, 5)
        assertEquals(ranges, SegmentCache(file()).get("a", 6)?.ranges)
    }

    @Test fun expiredEntriesAreMisses() = runTest {
        val c = SegmentCache(file())
        c.put("a", ranges, 0)
        c.put("b", emptyList(), 0)
        val day = 24L * 60 * 60 * 1000
        assertNull(c.get("b", 7 * day))
        assertNotNull(c.get("a", 7 * day))
        assertNull(c.get("a", 30 * day))
    }

    @Test fun evictsOldestBeyondCap() = runTest {
        val c = SegmentCache(file())
        for (i in 0 until SegmentCache.MAX_ENTRIES + 5) c.put("k$i", ranges, i.toLong())
        for (i in 0 until 5) assertNull("k$i", c.get("k$i", 10_000))
        for (i in 5 until SegmentCache.MAX_ENTRIES + 5) assertNotNull("k$i", c.get("k$i", 10_000))
        assertEquals(ranges, SegmentCache(file()).get("k${SegmentCache.MAX_ENTRIES + 4}", 10_000)?.ranges)
    }

    @Test fun entryFromTheFutureIsStale() = runTest {
        val c = SegmentCache(file())
        c.put("a", ranges, 1_000)
        assertNull(c.get("a", 999))
        assertNotNull(c.get("a", 1_000))
    }

    @Test fun clearDeletesFileAndEntries() = runTest {
        val c = SegmentCache(file())
        c.put("a", ranges, 5)
        assertEquals(true, file().exists())
        c.clear()
        assertEquals(false, file().exists())
        assertNull(c.get("a", 6))
        assertNull(SegmentCache(file()).get("a", 6))
        c.clear() // safe when the file is missing
    }
}
