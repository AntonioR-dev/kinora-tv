package it.homecinema.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SpeedMenuTest {
    @Test fun labels() {
        val us = SpeedMenu.SPEEDS.map { SpeedMenu.label(it, Locale.US) }
        assertEquals(listOf("2×", "1.5×", "1.25×", "1×", "0.75×", "0.5×"), us)
        val italian = SpeedMenu.SPEEDS.map { SpeedMenu.label(it, Locale.ITALY) }
        assertEquals(listOf("2×", "1,5×", "1,25×", "1×", "0,75×", "0,5×"), italian)
    }

    @Test fun position() {
        assertEquals(3, SpeedMenu.indexOf(1f))
        assertEquals(0, SpeedMenu.indexOf(2f))
        assertEquals(1, SpeedMenu.indexOf(1.5000001f))
        assertEquals(-1, SpeedMenu.indexOf(3f))
    }

    @Test fun speedUnavailable() {
        assertTrue(SpeedMenu.unavailable(requested = 1.5f, actual = 1f))
        assertFalse(SpeedMenu.unavailable(requested = 1.5f, actual = 1.5f))
        assertFalse(SpeedMenu.unavailable(requested = 1f, actual = 1f))
    }

    @Test fun zoomModes() {
        assertEquals(listOf(ZoomMode.FIT, ZoomMode.ZOOM, ZoomMode.FILL), ZoomMode.entries)
    }
}
