package it.homecinema.tv.ui.player

import it.homecinema.tv.segments.EndCredits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What PlayerUiState.updateNextUp does, without the player and the controls. */
class NextUpStateTest {
    private val dur = 45 * 60_000L
    private val state = NextUpState(leadMs = 10_000, autoplay = true)

    private fun tick(position: Long, unobstructed: Boolean = true) =
        state.update(position, dur, deltaRealtimeMs = 1_000, isPlaying = true, unobstructed = unobstructed)

    /** Ticks at [position] until the switch is due; the number of ticks, or null if it never is. */
    private fun ticksToSwitch(position: Long): Int? = (1..30).firstOrNull { tick(position) }

    @Test fun creditsArrivingWhileTheFallbackCardIsShownStartAFullCountdown() {
        val position = dur - 8_000
        assertFalse(tick(position))
        assertTrue(state.armed)
        assertEquals(8, state.seconds)
        state.credits = EndCredits(dur - 60_000, switchEarly = true)
        assertFalse(tick(position))
        assertTrue(state.armed)
        assertEquals(8, state.seconds)
        assertEquals(9, ticksToSwitch(position))
    }

    @Test fun creditsStillAheadTakeTheFallbackCardAway() {
        tick(dur - 8_000)
        state.credits = EndCredits(dur - 9_000, switchEarly = true)
        assertFalse(tick(dur - 8_000))
        assertFalse(state.armed)
        tick(dur - 4_000)
        assertTrue(state.armed)
    }

    @Test fun dismissedThenSeekingBackBringsTheCardAndAFullCountdownBack() {
        state.credits = EndCredits(dur - 120_000, switchEarly = true)
        val inCredits = dur - 100_000
        repeat(4) { tick(inCredits) }
        assertEquals(7, state.seconds)
        state.dismissed = true
        assertNull(ticksToSwitch(inCredits))
        tick(dur - 200_000)
        assertFalse(state.armed)
        assertFalse(state.dismissed)
        tick(inCredits)
        assertEquals(10, state.seconds)
        assertEquals(10, ticksToSwitch(inCredits))
    }

    @Test fun controlsFreezeTheCountdown() {
        state.credits = EndCredits(dur - 120_000, switchEarly = true)
        tick(dur - 100_000)
        repeat(30) { assertFalse(tick(dur - 100_000, unobstructed = false)) }
        assertEquals(10, state.seconds)
    }

    @Test fun withoutAnEarlySwitchTheCardShowsButCountsOnlyNearTheEnd() {
        state.credits = EndCredits(dur - 600_000, switchEarly = false)
        assertNull(ticksToSwitch(dur - 500_000))
        assertTrue(state.armed)
        assertNull(state.seconds)
        tick(dur - 9_000)
        assertEquals(9, state.seconds)
    }

    @Test fun dismissedStaysDismissedWhenLaterCreditsArrive() {
        tick(dur - 8_000)
        state.dismissed = true
        state.credits = EndCredits(dur - 9_000, switchEarly = true)
        tick(dur - 8_000)
        assertFalse(state.armed)
        assertTrue(state.dismissed)
        tick(dur - 4_000)
        assertTrue(state.armed)
        assertTrue(state.dismissed)
        assertNull(ticksToSwitch(dur - 4_000))
        tick(dur)
        assertTrue(state.dismissed)
    }

    @Test fun seekingBeforeTheCardClearsTheDismissalAfterLaterCredits() {
        tick(dur - 8_000)
        state.dismissed = true
        state.credits = EndCredits(dur - 9_000, switchEarly = true)
        tick(dur - 8_000)
        tick(dur - 4_000)
        tick(dur - 60_000)
        assertFalse(state.dismissed)
    }
}
