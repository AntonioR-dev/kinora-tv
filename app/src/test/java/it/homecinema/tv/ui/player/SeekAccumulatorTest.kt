package it.homecinema.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekAccumulatorTest {
    private val hour = 3_600_000L

    @Test fun firstPress() {
        val acc = SeekAccumulator()
        assertNull(acc.targetMs)
        assertTrue(acc.step(1, 0, 60_000, hour))
        assertEquals(90_000L, acc.targetMs)
        val back = SeekAccumulator()
        assertTrue(back.step(-1, 0, 60_000, hour))
        assertEquals(50_000L, back.targetMs)
    }

    @Test fun repeatsOneInThree() {
        val acc = SeekAccumulator()
        acc.step(1, 0, 0, hour)
        assertFalse(acc.step(1, 1, 0, hour))
        assertFalse(acc.step(1, 2, 0, hour))
        assertEquals(30_000L, acc.targetMs)
        assertTrue(acc.step(1, 3, 0, hour))
        assertEquals(60_000L, acc.targetMs)
        assertFalse(acc.step(1, 4, 0, hour))
        assertTrue(acc.step(1, 6, 0, hour))
    }

    @Test fun growingSteps() {
        assertEquals(30_000L, SeekAccumulator.stepMs(1, 1, 10_000, 30_000))
        assertEquals(30_000L, SeekAccumulator.stepMs(1, 4, 10_000, 30_000))
        assertEquals(90_000L, SeekAccumulator.stepMs(1, 5, 10_000, 30_000))
        assertEquals(90_000L, SeekAccumulator.stepMs(1, 12, 10_000, 30_000))
        assertEquals(180_000L, SeekAccumulator.stepMs(1, 13, 10_000, 30_000))
        assertEquals(-10_000L, SeekAccumulator.stepMs(-1, 1, 10_000, 30_000))
        assertEquals(-30_000L, SeekAccumulator.stepMs(-1, 5, 10_000, 30_000))
        assertEquals(-60_000L, SeekAccumulator.stepMs(-1, 20, 10_000, 30_000))
    }

    @Test fun holdingDown() {
        // 13 accepted steps (repeats 0, 3, ..., 36): 4×30 s + 8×90 s + 1×180 s.
        val acc = SeekAccumulator()
        for (repeat in 0..36) acc.step(1, repeat, 0, 10 * hour)
        assertEquals(4 * 30_000L + 8 * 90_000L + 180_000L, acc.targetMs)
    }

    @Test fun newPressRestartsFromFirstStep() {
        val acc = SeekAccumulator()
        for (repeat in 0..12) acc.step(1, repeat, 0, 10 * hour) // 5 steps: the last one is triple
        assertEquals(4 * 30_000L + 90_000L, acc.targetMs)
        acc.step(1, 0, 0, 10 * hour) // single tap: 30 s again, from the target point
        assertEquals(4 * 30_000L + 90_000L + 30_000L, acc.targetMs)
        acc.step(-1, 0, 0, 10 * hour)
        assertEquals(4 * 30_000L + 90_000L + 20_000L, acc.targetMs)
    }

    @Test fun limits() {
        val acc = SeekAccumulator()
        acc.step(-1, 0, 4_000, hour)
        assertEquals(0L, acc.targetMs)
        val end = SeekAccumulator()
        end.step(1, 0, hour - 5_000, hour)
        assertEquals(hour - 1_000, end.targetMs)
        // Unknown duration: only 0 is limited.
        val unknown = SeekAccumulator()
        unknown.step(1, 0, 10_000, -9_223_372_036_854_775_807L)
        assertEquals(40_000L, unknown.targetMs)
    }

    @Test fun commitAndCancel() {
        val acc = SeekAccumulator()
        acc.step(1, 0, 0, hour)
        assertEquals(30_000L, acc.commit())
        assertNull(acc.targetMs)
        assertNull(acc.commit())
        acc.step(1, 0, 100_000, hour)
        acc.cancel()
        assertNull(acc.targetMs)
        // After the commit it starts again from the current position.
        acc.step(1, 0, 200_000, hour)
        assertEquals(230_000L, acc.targetMs)
    }
}
