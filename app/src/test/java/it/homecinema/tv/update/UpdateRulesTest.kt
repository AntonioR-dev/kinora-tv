package it.homecinema.tv.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRulesTest {
    private val day = UpdateRules.AUTOMATIC_EVERY_MS
    private val hour = 60L * 60 * 1000
    private val now = 100 * day

    private fun due(last: Long = 0, auto: Boolean = true, release: Boolean = true, pause: Long = 0) =
        UpdateRules.automaticDue(release, auto, last, pause, now)

    @Test fun dueWhenNeverAsked() = assertTrue(due())

    @Test fun onceADay() {
        assertFalse(due(last = now - day + 1))
        assertTrue(due(last = now - day))
    }

    @Test fun clockMovedBackExpiresTheLastAttempt() = assertTrue(due(last = now + hour))

    @Test fun notWhenOffNorOutsideRelease() {
        assertFalse(due(auto = false))
        assertFalse(due(release = false))
    }

    @Test fun pause() {
        assertFalse(due(pause = now + 1))
        assertTrue(due(pause = now))
        // Further away than the longest pause: the clock was moved back.
        assertTrue(due(pause = now + UpdateRules.MAX_PAUSE_MS + 1))
    }

    @Test fun pauseLength() {
        assertEquals(hour, UpdateRules.pauseMs(null))
        assertEquals(hour, UpdateRules.pauseMs(0))
        assertEquals(90_000, UpdateRules.pauseMs(90))
        assertEquals(UpdateRules.MAX_PAUSE_MS, UpdateRules.pauseMs(Int.MAX_VALUE))
    }

    @Test fun offersOnlyAStrictlyNewerStoredTag() {
        assertEquals("0.12.0-beta", UpdateRules.available("v0.12.0-beta", "0.11.0-beta"))
        assertNull(UpdateRules.available("0.11.0-beta", "0.11.0-beta"))
        assertNull(UpdateRules.available("0.10.0-beta", "0.11.0-beta"))
        assertNull(UpdateRules.available("nonsense", "0.11.0-beta"))
        assertNull(UpdateRules.available(null, "0.11.0-beta"))
    }

    @Test fun status() {
        fun of(check: CheckState, tag: String?) = UpdateRules.status(check, tag, "0.11.0-beta")
        assertEquals(UpdateStatus.None, of(CheckState.IDLE, null))
        assertEquals(UpdateStatus.UpToDate, of(CheckState.IDLE, "0.11.0-beta"))
        assertEquals(UpdateStatus.Checking, of(CheckState.RUNNING, null))
        assertEquals(UpdateStatus.Failed, of(CheckState.FAILED, "0.11.0-beta"))
        assertEquals(UpdateStatus.Busy, of(CheckState.BUSY, null))
        assertEquals(UpdateStatus.Available("0.12.0"), of(CheckState.FAILED, "0.12.0"))
    }
}
