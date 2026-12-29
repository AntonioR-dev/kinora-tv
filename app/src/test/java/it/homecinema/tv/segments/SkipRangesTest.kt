package it.homecinema.tv.segments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipRangesTest {
    private val duration = 2_700_000L // 45 min: Next-up window starts at 2_660_000, 85% = 2_295_000

    private fun intro(s: Long, e: Long) = SkipRange(SkipKind.INTRO, s, e)
    private fun recap(s: Long, e: Long) = SkipRange(SkipKind.RECAP, s, e)

    @Test fun validRange() = assertTrue(SkipRanges.valid(intro(60_000, 120_000), duration))
    @Test fun lengthBounds() {
        assertFalse(SkipRanges.valid(intro(60_000, 69_000), duration))
        assertTrue(SkipRanges.valid(intro(60_000, 70_000), duration))
        assertTrue(SkipRanges.valid(intro(60_000, 360_000), duration))
        assertFalse(SkipRanges.valid(intro(60_000, 361_000), duration))
    }
    @Test fun negativeStartRejected() = assertFalse(SkipRanges.valid(intro(-1, 60_000), duration))
    @Test fun endBeyondDurationRejected() = assertFalse(SkipRanges.valid(intro(60_000, duration + 1), duration))
    @Test fun endBeyond85PercentRejected() {
        assertTrue(SkipRanges.valid(intro(2_200_000, 2_290_000), duration))
        assertFalse(SkipRanges.valid(intro(2_200_000, 2_300_000), duration))
    }
    @Test fun endInsideNextUpWindowRejected() {
        // Window starts at 360_000 on a 400 s file (lead 40 s); both ranges end inside it.
        assertFalse(SkipRanges.valid(intro(300_000, 370_000), 400_000L))
        assertFalse(SkipRanges.valid(intro(100_000, 395_000), 400_000L))
    }
    @Test fun unknownDuration() {
        assertFalse(SkipRanges.valid(intro(60_000, 120_000), -9223372036854775807L))
        assertFalse(SkipRanges.valid(intro(60_000, 120_000), 0))
    }

    @Test fun mergeUnknownDurationIsEmpty() {
        assertTrue(SkipRanges.merge(listOf(intro(60_000, 120_000)), emptyList(), emptyList(), -9223372036854775807L).isEmpty())
    }
    @Test fun mergeDropsInvalid() {
        assertTrue(SkipRanges.merge(listOf(intro(0, 9_000), intro(0, 301_000)), emptyList(), listOf(recap(0, 0)), duration).isEmpty())
    }
    @Test fun chapterBeatsOnline() {
        val c = intro(60_000, 120_000)
        val o = intro(70_000, 130_000)
        assertEquals(listOf(c), SkipRanges.merge(listOf(c), emptyList(), listOf(o), duration))
    }
    @Test fun onlineFillsMissingKind() {
        val c = intro(60_000, 120_000)
        val o = recap(0, 30_000)
        assertEquals(listOf(o, c), SkipRanges.merge(listOf(c), emptyList(), listOf(o), duration))
    }
    @Test fun invalidChapterFallsBackToOnline() {
        val o = intro(70_000, 130_000)
        assertEquals(listOf(o), SkipRanges.merge(listOf(intro(0, 5_000)), emptyList(), listOf(o), duration))
    }
    @Test fun firstValidPerKind() {
        val first = intro(60_000, 120_000)
        val result = SkipRanges.merge(emptyList(), emptyList(), listOf(intro(0, 5_000), first, intro(200_000, 260_000)), duration)
        assertEquals(listOf(first), result)
    }
    @Test fun recapEarlierOverlapTrimmedToIntroStart() {
        val r = recap(0, 90_000)
        val i = intro(60_000, 150_000)
        assertEquals(listOf(recap(0, 60_000), i), SkipRanges.merge(emptyList(), emptyList(), listOf(i, r), duration))
    }
    @Test fun recapEarlierTrimmedTooShortDropped() {
        val i = intro(60_000, 150_000)
        assertEquals(listOf(i), SkipRanges.merge(emptyList(), emptyList(), listOf(i, recap(55_000, 100_000)), duration))
    }
    @Test fun introEarlierOverlapTrimsRecapStart() {
        val i = intro(0, 60_000)
        val r = recap(30_000, 120_000)
        assertEquals(listOf(i, recap(60_000, 120_000)), SkipRanges.merge(listOf(i), emptyList(), listOf(r), duration))
    }
    @Test fun introEarlierTrimmedTooShortDropped() {
        val i = intro(0, 60_000)
        assertEquals(listOf(i), SkipRanges.merge(listOf(i), emptyList(), listOf(recap(30_000, 65_000)), duration))
    }
    @Test fun introContainingRecapDropsRecap() {
        val i = intro(0, 120_000)
        assertEquals(listOf(i), SkipRanges.merge(listOf(i), emptyList(), listOf(recap(20_000, 80_000)), duration))
    }
    @Test fun nonOverlappingKeptAndSorted() {
        val i = intro(100_000, 160_000)
        val r = recap(0, 50_000)
        assertEquals(listOf(r, i), SkipRanges.merge(listOf(i, r), emptyList(), emptyList(), duration))
    }

    @Test fun chaptersThenServerThenOnlineForEachKind() {
        for (make in listOf(::intro, ::recap)) {
            val c = make(60_000, 120_000)
            val s = make(70_000, 130_000)
            val o = make(80_000, 140_000)
            assertEquals(listOf(c), SkipRanges.merge(listOf(c), listOf(s), listOf(o), duration))
            assertEquals(listOf(s), SkipRanges.merge(emptyList(), listOf(s), listOf(o), duration))
            assertEquals(listOf(o), SkipRanges.merge(emptyList(), emptyList(), listOf(o), duration))
        }
    }
    @Test fun invalidChapterFallsBackToServer() {
        val s = intro(70_000, 130_000)
        val o = intro(80_000, 140_000)
        assertEquals(listOf(s), SkipRanges.merge(listOf(intro(0, 5_000)), listOf(s), listOf(o), duration))
    }
    @Test fun invalidServerFallsBackToOnline() {
        val o = recap(80_000, 140_000)
        assertEquals(listOf(o), SkipRanges.merge(emptyList(), listOf(recap(0, 5_000)), listOf(o), duration))
    }
}
