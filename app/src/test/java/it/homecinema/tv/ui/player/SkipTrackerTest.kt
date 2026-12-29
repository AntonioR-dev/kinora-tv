package it.homecinema.tv.ui.player

import it.homecinema.tv.segments.SkipKind
import it.homecinema.tv.segments.SkipRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SkipTrackerTest {
    private val intro = SkipRange(SkipKind.INTRO, 60_000, 150_000)
    private val recap = SkipRange(SkipKind.RECAP, 0, 40_000)
    private val tracker = SkipTracker()

    @Test fun emptyRangesGiveNull() = assertNull(tracker.update(5_000, emptyList()))

    @Test fun outsideTheRangeGivesNull() {
        assertNull(tracker.update(10_000, listOf(intro)))
        assertNull(tracker.update(150_000, listOf(intro)))
    }

    @Test fun showsThenHidesAfterTenSeconds() {
        val ranges = listOf(intro)
        assertNull(tracker.update(59_500, ranges))
        assertEquals(intro, tracker.update(60_000, ranges))
        assertEquals(intro, tracker.update(69_500, ranges))
        assertNull(tracker.update(70_000, ranges))
        assertNull(tracker.update(100_000, ranges))
    }

    @Test fun hiddenOneSecondBeforeTheEnd() {
        val short = SkipRange(SkipKind.INTRO, 0, 6_000)
        assertEquals(short, tracker.update(0, listOf(short)))
        assertEquals(short, tracker.update(4_999, listOf(short)))
        assertNull(tracker.update(5_000, listOf(short)))
        // After the skip seek the position is at the end.
        assertNull(tracker.update(6_000, listOf(short)))
    }

    @Test fun dismissHidesUntilTheRangeIsLeft() {
        val ranges = listOf(intro)
        assertEquals(intro, tracker.update(61_000, ranges))
        tracker.dismiss(intro)
        assertNull(tracker.update(62_000, ranges))
        assertNull(tracker.update(63_000, ranges))
        // Leaving the range and coming back re-arms it.
        assertNull(tracker.update(30_000, ranges))
        assertEquals(intro, tracker.update(100_000, ranges))
        assertEquals(intro, tracker.update(109_000, ranges))
        assertNull(tracker.update(110_000, ranges))
    }

    @Test fun enteringMidRangeShowsForTenSeconds() {
        val ranges = listOf(intro)
        assertEquals(intro, tracker.update(100_000, ranges))
        assertEquals(intro, tracker.update(109_999, ranges))
        assertNull(tracker.update(110_000, ranges))
    }

    @Test fun seekingBackIntoTheRangeRearms() {
        val ranges = listOf(intro)
        assertEquals(intro, tracker.update(61_000, ranges))
        assertNull(tracker.update(80_000, ranges))
        assertNull(tracker.update(160_000, ranges))
        assertEquals(intro, tracker.update(70_000, ranges))
        assertEquals(intro, tracker.update(79_000, ranges))
        assertNull(tracker.update(80_000, ranges))
    }

    @Test fun rangesAreIndependent() {
        val ranges = listOf(recap, intro)
        assertEquals(recap, tracker.update(1_000, ranges))
        tracker.dismiss(recap)
        assertNull(tracker.update(5_000, ranges))
        assertEquals(intro, tracker.update(61_000, ranges))
        assertEquals(intro, tracker.update(65_000, ranges))
        assertNull(tracker.update(71_000, ranges))
        // The recap, dismissed and left, shows again when re-entered.
        assertEquals(recap, tracker.update(2_000, ranges))
    }

    // Ranges published again with other bounds.

    @Test fun dismissedStaysHiddenWhenTheRangeMoves() {
        val moved = listOf(
            SkipRange(SkipKind.INTRO, 70_000, 160_000),
            SkipRange(SkipKind.INTRO, 50_000, 140_000),
            SkipRange(SkipKind.INTRO, 60_000, 170_000),
        )
        for (next in moved) {
            val tracker = SkipTracker()
            assertEquals(intro, tracker.update(63_000, listOf(intro)))
            tracker.dismiss(intro)
            // Also while the position is before the new start.
            assertNull(tracker.update(63_500, listOf(next)))
            assertNull(tracker.update(75_000, listOf(next)))
        }
    }

    @Test fun republishingDoesNotRestartTheTenSeconds() {
        val longer = SkipRange(SkipKind.INTRO, 58_000, 170_000)
        assertEquals(intro, tracker.update(61_000, listOf(intro)))
        assertEquals(longer, tracker.update(65_000, listOf(longer)))
        assertNull(tracker.update(71_000, listOf(longer)))
        assertNull(tracker.update(72_000, listOf(intro)))
    }

    @Test fun anotherKindOrNoOverlapIsNotCarried() {
        val asRecap = SkipRange(SkipKind.RECAP, 60_000, 150_000)
        assertEquals(intro, tracker.update(61_000, listOf(intro)))
        tracker.dismiss(intro)
        assertEquals(asRecap, tracker.update(62_000, listOf(asRecap)))

        val adjacent = SkipRange(SkipKind.RECAP, 150_000, 200_000)
        tracker.dismiss(asRecap)
        assertEquals(adjacent, tracker.update(150_000, listOf(adjacent)))
    }

    @Test fun leavingTheOldAndNewRangeRearms() {
        val later = SkipRange(SkipKind.INTRO, 70_000, 160_000)
        assertEquals(intro, tracker.update(63_000, listOf(intro)))
        tracker.dismiss(intro)
        assertNull(tracker.update(64_000, listOf(later)))
        assertNull(tracker.update(30_000, listOf(later)))
        assertEquals(later, tracker.update(80_000, listOf(later)))
    }

    @Test fun skippedToTheOldEndInsideALongerRangeStaysHidden() {
        val longer = SkipRange(SkipKind.INTRO, 60_000, 180_000)
        assertEquals(intro, tracker.update(61_000, listOf(intro)))
        tracker.dismiss(intro)
        assertNull(tracker.update(150_000, listOf(longer)))
        assertNull(tracker.update(155_000, listOf(longer)))
    }
}
