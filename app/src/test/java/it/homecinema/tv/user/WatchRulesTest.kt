package it.homecinema.tv.user

import it.homecinema.tv.user.WatchRules.Outcome
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchRulesTest {
    private val twoHours = 2 * 60 * 60 * 1000L

    @Test fun belowTwoMinutesIsIgnored() {
        assertEquals(Outcome.Ignore, WatchRules.onPosition(119_000, twoHours))
        assertEquals(Outcome.Ignore, WatchRules.onPosition(119_999, twoHours))
    }

    @Test fun fromTwoMinutesIsKept() {
        assertEquals(Outcome.Keep(120_000), WatchRules.onPosition(120_000, twoHours))
    }

    @Test fun ninetyPercentBoundary() {
        // 89.9% of 1,000,000 ms = 899,000; 90% = 900,000
        assertEquals(Outcome.Keep(899_000), WatchRules.onPosition(899_000, 1_000_000))
        assertEquals(Outcome.Keep(899_999), WatchRules.onPosition(899_999, 1_000_000))
        assertEquals(Outcome.Watched, WatchRules.onPosition(900_000, 1_000_000))
        assertEquals(Outcome.Watched, WatchRules.onPosition(1_200_000, 1_000_000)) // past the end
    }

    @Test fun zeroOrUnknownDurationKeepsPositionWithoutPercentage() {
        assertEquals(Outcome.Keep(600_000), WatchRules.onPosition(600_000, 0))
        assertEquals(Outcome.Keep(600_000), WatchRules.onPosition(600_000, -1))
        assertEquals(Outcome.Ignore, WatchRules.onPosition(60_000, 0))
        assertNull(WatchRules.fraction(progress(600_000, 0)))
        assertNull(WatchRules.fraction(progress(600_000, -1)))
    }

    @Test fun shortVideoWatchedToTheEndBecomesWatched() {
        // The 90% threshold applies before the 2-minute threshold.
        assertEquals(Outcome.Watched, WatchRules.onPosition(95_000, 100_000))
        assertEquals(Outcome.Ignore, WatchRules.onPosition(50_000, 100_000))
    }

    @Test fun zeroOrNegativePositionIsIgnored() {
        assertEquals(Outcome.Ignore, WatchRules.onPosition(0, 1_000_000))
        assertEquals(Outcome.Ignore, WatchRules.onPosition(-5, 0))
    }

    @Test fun fraction() {
        assertEquals(0.25f, WatchRules.fraction(progress(250_000, 1_000_000))!!, 1e-6f)
        assertEquals(1f, WatchRules.fraction(progress(2_000_000, 1_000_000))!!, 1e-6f)
    }

    private fun progress(pos: Long, dur: Long) =
        Progress(UserMediaType.MOVIE, "m:x", positionMs = pos, durationMs = dur, updatedMs = 1)
}
