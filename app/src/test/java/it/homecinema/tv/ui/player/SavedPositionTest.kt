package it.homecinema.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the card says after the drive was removed. */
class SavedPositionTest {
    private val duration = 60L * 60 * 1000
    private val middle = duration / 2

    @Test
    fun `a position kept in the history is told`() {
        assertEquals(middle, savedPosition(hasHistory = true, ready = true, positionMs = middle, durationMs = duration))
    }

    @Test
    fun `nothing is told when nothing was saved`() {
        assertNull(savedPosition(hasHistory = false, ready = true, positionMs = middle, durationMs = duration))
        assertNull(savedPosition(hasHistory = true, ready = false, positionMs = middle, durationMs = duration))
        assertNull(savedPosition(hasHistory = true, ready = true, positionMs = middle, durationMs = -1))
        assertNull("just started", savedPosition(true, true, 1_000, duration))
        assertNull("watched", savedPosition(true, true, duration - 1_000, duration))
    }
}
