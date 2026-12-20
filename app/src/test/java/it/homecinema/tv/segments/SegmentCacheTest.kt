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

    private val ranges = Segments(listOf(SkipRange(SkipKind.INTRO, 1000, 50000), SkipRange(SkipKind.RECAP, 0, 900)))
    private fun file() = File(tmp.root, "segments/cache.json")

    @Test fun roundTripIncludingNegative() = runTest {
        val c = SegmentCache(file())
        c.put("a", ranges, 10)
        c.put("b", Segments(), 10)
        assertEquals(ranges, c.get("a", 11)?.segments)
        assertEquals(Segments(), c.get("b", 11)?.segments)
        assertNull(c.get("missing", 11))
    }

    @Test fun corruptFileIsEmptyAndRecovers() = runTest {
        file().apply { parentFile!!.mkdirs(); writeText("{not json") }
        val c = SegmentCache(file())
        assertNull(c.get("a", 1))
        c.put("a", ranges, 1)
        assertEquals(ranges, SegmentCache(file()).get("a", 2)?.segments)
    }

    @Test fun persistsAcrossInstances() = runTest {
        SegmentCache(file()).put("a", ranges, 5)
        assertEquals(ranges, SegmentCache(file()).get("a", 6)?.segments)
    }

    @Test fun creditsRoundTripAndLiveAsPositive() = runTest {
        val credits = Segments(credits = listOf(CreditsMark(5_000, null)))
        val ended = Segments(credits = listOf(CreditsMark(5_000, 9_000), CreditsMark(12_000, null)))
        SegmentCache(file()).apply {
            put("a", credits, 0)
            put("b", ended, 0)
        }
        val c = SegmentCache(file())
        val week = 7L * 24 * 60 * 60 * 1000
        assertEquals(credits, c.get("a", week)?.segments)
        assertEquals(ended, c.get("b", week)?.segments)
    }

    @Test fun entriesOfAnOlderVersionAreMisses() = runTest {
        file().apply {
            parentFile!!.mkdirs()
            writeText("""{"entries":{"a":{"fetchedMs":1,"ranges":[]},"b":{"fetchedMs":1,"ranges":[{"kind":"INTRO","startMs":1,"endMs":2}]}}}""")
        }
        val c = SegmentCache(file())
        assertNull(c.get("a", 2))
        assertNull(c.get("b", 2))
        c.put("a", ranges, 2)
        assertEquals(ranges, SegmentCache(file()).get("a", 3)?.segments)
    }

    @Test fun versionTwoEntryWithASingleCreditsObjectIsAMissAndSparesTheRest() = runTest {
        file().apply {
            parentFile!!.mkdirs()
            writeText(
                """{"entries":{"old":{"fetchedMs":1,"ranges":[],"credits":{"startMs":5},"version":2},""" +
                    """"new":{"fetchedMs":1,"ranges":[],"creditsList":[{"startMs":5}],"version":3}}}""",
            )
        }
        val c = SegmentCache(file())
        assertNull(c.get("old", 2))
        assertEquals(Segments(credits = listOf(CreditsMark(5, null))), c.get("new", 2)?.segments)
    }

    @Test fun expiredEntriesAreMisses() = runTest {
        val c = SegmentCache(file())
        c.put("a", ranges, 0)
        c.put("b", Segments(), 0)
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
        assertEquals(ranges, SegmentCache(file()).get("k${SegmentCache.MAX_ENTRIES + 4}", 10_000)?.segments)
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
