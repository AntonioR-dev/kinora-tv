package it.homecinema.tv.ui.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchIntroTest {
    @Test
    fun shouldPlayTruthTable() {
        for (mask in 0 until 16) {
            val enabled = mask and 1 != 0
            val first = mask and 2 != 0
            val restored = mask and 4 != 0
            val anim = mask and 8 != 0
            assertEquals(enabled && first && !restored && anim, shouldPlay(enabled, first, restored, anim))
        }
    }

    @Test
    fun startIsOneTileOnly() {
        val f = frameAt(0, null)
        assertEquals(1f, f.overlayAlpha, 0f)
        assertEquals(0f, f.tileAlpha, 0f)
        assertEquals(0f, f.neighbourAlpha, 0f)
        assertEquals(0f, f.ringAlpha, 0f)
        assertEquals(0f, f.wordAlpha, 0f)
        assertEquals(0f, f.scroll, 0f)
        val m = frameAt(MARK_IN_END, null)
        assertEquals(1f, m.tileAlpha, 1e-4f)
        assertEquals(1f, m.tileScale, 1e-4f)
        assertEquals(0f, m.neighbourAlpha, 0f)
        assertEquals(0f, m.scroll, 0f)
        assertEquals(0f, m.wordAlpha, 0f)
        assertEquals(1f, m.lockupShift, 0f)
    }

    @Test
    fun scrollStepsAreDiscrete() {
        for (ms in 0L..550L step 10) assertEquals(0f, frameAt(ms, null).scroll, 0f)
        for (ms in 1100L..1250L step 10) assertEquals(1f, frameAt(ms, null).scroll, 0f)
        for (ms in 1800L..1950L step 10) assertEquals(2f, frameAt(ms, null).scroll, 0f)
        for (ms in 2550L..TOTAL step 10) assertEquals(3f, frameAt(ms, null).scroll, 0f)
        var prev = 0f
        for (ms in 0L..TOTAL step 10) {
            val s = frameAt(ms, null).scroll
            assertTrue(s >= prev)
            assertTrue(s in 0f..3f)
            prev = s
        }
    }

    @Test
    fun wordmarkOnlyAfterScroll() {
        for (ms in 0L..SCROLL_END step 10) assertEquals(0f, frameAt(ms, null).wordAlpha, 0f)
        assertEquals(1f, frameAt(WORD_END, null).wordAlpha, 1e-4f)
        for (ms in WORD_END..TOTAL step 10) assertEquals(0f, frameAt(ms, null).lockupShift, 1e-4f)
    }

    @Test
    fun holdIsFullLogo() {
        for (ms in HOLD_START..EXIT_START step 10) {
            val f = frameAt(ms, null)
            assertEquals(3f, f.scroll, 0f)
            assertEquals(1f, f.tileAlpha, 1e-4f)
            assertEquals(1f, f.neighbourAlpha, 1e-4f)
            assertEquals(1f, f.ringAlpha, 1e-4f)
            assertEquals(1f, f.wordAlpha, 1e-4f)
            assertEquals(1f, f.ringScale, 1e-4f)
            if (ms < EXIT_START) assertEquals(1f, f.overlayAlpha, 0f)
        }
    }

    @Test
    fun tileLookByOffset() {
        assertEquals(1f, tileFill(0f), 1e-6f)
        for (d in listOf(1f, -1f, 2f, -2f)) assertEquals(0.27f, tileFill(d), 1e-6f)
        assertEquals(0.635f, tileFill(0.5f), 1e-6f)
        assertEquals(1f, tileBar(0f), 1e-6f)
        assertEquals(0.5f, tileBar(0.5f), 1e-6f)
        assertEquals(0.5f, tileBar(-0.5f), 1e-6f)
        assertEquals(0f, tileBar(1f), 1e-6f)
        assertEquals(0f, tileBar(-1f), 1e-6f)
        assertEquals(0f, tileX(3, 3f), 0f)
        assertEquals(-1f, tileX(2, 3f), 0f)
    }

    @Test
    fun monotonicElements() {
        var prev = frameAt(0, null)
        for (ms in 10L..TOTAL step 10) {
            val f = frameAt(ms, null)
            assertTrue(f.neighbourAlpha >= prev.neighbourAlpha - 1e-6f)
            assertTrue(f.wordAlpha >= prev.wordAlpha - 1e-6f)
            assertTrue(f.ringAlpha >= prev.ringAlpha - 1e-6f)
            assertTrue(f.overlayAlpha <= prev.overlayAlpha + 1e-6f)
            prev = f
        }
    }

    @Test
    fun endsAtTotalWithinBudget() {
        assertEquals(0f, frameAt(TOTAL, null).overlayAlpha, 1e-4f)
        assertTrue(isDone(TOTAL, null))
        assertFalse(isDone(TOTAL - 1, null))
        assertTrue(TOTAL <= 4500)
        assertEquals(5000L, HARD_CAP)
    }

    @Test
    fun forcedExitNearHardCap() {
        assertNull(forcedExitAt(4699, 1000, null))
        assertEquals(1000L, forcedExitAt(4700, 1000, null))
        assertNull(forcedExitAt(4700, EXIT_START, null))
        assertNull(forcedExitAt(4700, 1000, 900))
        assertNull(effectiveForcedExit(EXIT_START, EXIT_START + 10))
        assertTrue(isDone(1300, 1000))
        assertFalse(isDone(1299, 1000))
        assertEquals(1f, frameAt(1000, 1000).overlayAlpha, 0f)
        assertTrue(frameAt(1100, 1000).overlayAlpha < 1f)
    }

    @Test
    fun homeReadyAfterScrollOrDone() {
        assertTrue(HOME_READY >= WORD_END)
        assertFalse(isHomeReady(HOME_READY - 1, null, false))
        assertTrue(isHomeReady(HOME_READY, null, false))
        assertTrue(isHomeReady(0, null, true))
        assertTrue(isHomeReady(1000, 900, false))
    }

    @Test
    fun forcedFadeIsTimedOnWallTime() {
        // The clock stalls (ms stays at 1000) but wall time runs: the fade still completes.
        assertEquals(0.5f, frameAt(1000, 1000, 4850, 4700).overlayAlpha, 1e-4f)
        assertFalse(isDone(1000, 1000, 4850, 4700))
        assertFalse(isDone(1000, 1000, 4899, 4600))
        assertTrue(isDone(1000, 1000, 4900, 4600))
        assertEquals(0f, forcedFadeAlpha(5100, 4700), 0f)
    }

    @Test
    fun frameIgnoresForcedExitAtOrAfterExitStart() {
        assertEquals(frameAt(EXIT_START + 50, null), frameAt(EXIT_START + 50, EXIT_START))
        assertEquals(frameAt(EXIT_START + 50, null), frameAt(EXIT_START + 50, EXIT_START + 10))
    }

    @Test
    fun normalExitCutAtHardCap() {
        assertFalse(isDone(3800, null, 4700))
        assertTrue(isDone(3800, null, HARD_CAP))
    }

    @Test
    fun wallStepClamped() {
        assertEquals(1000L, advanceWall(0, 10_000))
        assertEquals(16L, advanceWall(0, 16))
    }

    @Test
    fun hardCapForcesExit() {
        assertTrue(isDone(100, null, HARD_CAP))
        assertFalse(isDone(100, null, HARD_CAP - 1))
    }

    @Test
    fun advanceClampsStall() {
        assertEquals(50L, advance(0, 900))
        assertEquals(116L, advance(100, 16))
        assertEquals(HOLD_START - 1 + 50, advance(HOLD_START - 1, 900))
        assertEquals(HOLD_START + 400, advance(HOLD_START, 400))
        assertEquals(HOLD_START + MAX_WALL_STEP, advance(HOLD_START, 10_000))
    }
}
