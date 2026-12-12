package it.homecinema.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerTimeTest {
    @Test fun format() {
        assertEquals("0:00", PlayerTime.format(0))
        assertEquals("0:59", PlayerTime.format(59_999))
        assertEquals("32:15", PlayerTime.format(1_935_000))
        assertEquals("59:59", PlayerTime.format(3_599_000))
        assertEquals("1:00:00", PlayerTime.format(3_600_000))
        assertEquals("1:05:49", PlayerTime.format(3_949_000))
        assertEquals("0:00", PlayerTime.format(-5_000))
    }

    @Test fun timeRemaining() {
        assertEquals("−1:05:49", PlayerTime.remaining(1_000_000, 4_949_000))
        assertEquals("−0:00", PlayerTime.remaining(10_000, 5_000))
        assertEquals("−1:00", PlayerTime.remaining(-1, 60_000))
    }

    @Test fun unknownDuration() {
        assertNull(PlayerTime.remaining(0, -9_223_372_036_854_775_807L)) // C.TIME_UNSET
        assertNull(PlayerTime.remaining(0, -1))
        assertNull(PlayerTime.remaining(0, 0))
    }

    @Test fun episodeSmallLine() {
        assertEquals("Show · S1 E3", PlayerTitles.smallLine(PlaybackInfo("Pilot", "Show · S1 E3")))
        // Episode without a title: the code is already the title, only the show is left.
        assertEquals("Show", PlayerTitles.smallLine(PlaybackInfo("S1 E3", "Show · S1 E3")))
        assertNull(PlayerTitles.smallLine(PlaybackInfo("Movie")))
        assertNull(PlayerTitles.smallLine(PlaybackInfo("Movie", " ")))
    }
}
