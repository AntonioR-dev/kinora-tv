package it.homecinema.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class SubtitleDelayTest {
    private fun step(current: Int, dir: Int, repeat: Int) = SubtitleDelayRules.step(current, dir, repeat)

    @Test fun normalStep() {
        assertEquals(100, step(0, 1, 0))
        assertEquals(-100, step(0, -1, 0))
        assertEquals(400, step(300, 1, 3))
        assertEquals(200, step(300, -1, 9))
    }

    @Test fun clampsAtLimits() {
        assertEquals(10_000, step(10_000, 1, 0))
        assertEquals(10_000, step(9_900, 1, 0))
        assertEquals(-10_000, step(-10_000, -1, 0))
        assertEquals(10_000, step(9_800, 1, 10))
        assertEquals(-10_000, step(-9_800, -1, 15))
    }

    @Test fun fastStepFromRepeat10() {
        assertEquals(700, step(600, 1, 9))
        assertEquals(1_100, step(600, 1, 10))
        assertEquals(100, step(600, -1, 25))
    }

    @Test fun snapsToTheGrid() {
        assertEquals(400, step(250, 1, 0))
        assertEquals(200, step(250, -1, 0))
    }

    @Test fun heldValueStopsAtZeroWhenCrossing() {
        assertEquals(0, step(200, -1, 12)) // would be -300
        assertEquals(0, step(-200, 1, 12))
        // Held further it stays at zero until the key is released.
        assertEquals(0, step(0, -1, 13))
        assertEquals(0, step(0, 1, 13))
        // A fresh press from zero moves.
        assertEquals(-100, step(0, -1, 0))
        assertEquals(100, step(0, 1, 0))
    }

    @Test fun freshPressPassesThroughZero() {
        // A fresh press (repeat 0) is never held back: 0.1 -> 0.0 -> -0.1 in two presses.
        assertEquals(0, step(100, -1, 0))
        assertEquals(-100, step(0, -1, 0))
        assertEquals(100, step(0, 1, 0))
        // Off-grid values snap first, then move.
        assertEquals(-100, step(40, -1, 0))
    }

    @Test fun labels() {
        assertEquals("+0.3", SubtitleDelayRules.label(300, Locale.ENGLISH))
        assertEquals("−1.5", SubtitleDelayRules.label(-1500, Locale.ENGLISH))
        assertEquals("0.0", SubtitleDelayRules.label(0, Locale.ENGLISH))
        assertEquals("+0,3", SubtitleDelayRules.label(300, Locale.ITALIAN))
        assertEquals("−1,5", SubtitleDelayRules.label(-1500, Locale.ITALIAN))
        assertEquals("0,0", SubtitleDelayRules.label(0, Locale.ITALIAN))
        assertEquals("+10.0", SubtitleDelayRules.label(10_000, Locale.ENGLISH))
    }

    @Test fun shift() {
        assertEquals(4_700_000L, SubtitleDelayRules.shiftUs(5_000_000L, 300))
        assertEquals(5_300_000L, SubtitleDelayRules.shiftUs(5_000_000L, -300))
        assertEquals(5_000_000L, SubtitleDelayRules.shiftUs(5_000_000L, 0))
    }
}
