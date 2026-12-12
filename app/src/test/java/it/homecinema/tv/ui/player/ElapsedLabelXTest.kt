package it.homecinema.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ElapsedLabelXTest {
    @Test fun `centered under the position in the middle`() {
        assertEquals(450, elapsedLabelX(0.5f, 1000, 100, 80, 12))
    }

    @Test fun `kept inside the left edge`() {
        assertEquals(0, elapsedLabelX(0f, 1000, 100, 80, 12))
    }

    @Test fun `near the end it stops before the remaining label`() {
        val x = elapsedLabelX(1f, 1000, 100, 80, 12)
        assertEquals(1000 - 80 - 12 - 100, x)
        assertTrue(x + 100 + 12 <= 1000 - 80)
    }

    @Test fun `without an end label it reaches the right edge`() {
        assertEquals(900, elapsedLabelX(1f, 1000, 100, 0, 0))
    }

    @Test fun `labels wider than the bar do not go negative`() {
        assertEquals(0, elapsedLabelX(1f, 100, 90, 50, 12))
    }
}
