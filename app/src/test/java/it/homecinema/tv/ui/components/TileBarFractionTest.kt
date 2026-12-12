package it.homecinema.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TileBarFractionTest {
    @Test fun `watched item shows no bar`() {
        assertNull(tileBarFraction(watched = true, fraction = null))
    }

    @Test fun `watched item shows no bar even with leftover progress`() {
        assertNull(tileBarFraction(watched = true, fraction = 0.4f))
    }

    @Test fun `unwatched item with progress shows it`() {
        assertEquals(0.4f, tileBarFraction(watched = false, fraction = 0.4f))
    }

    @Test fun `unwatched item without progress shows no bar`() {
        assertNull(tileBarFraction(watched = false, fraction = null))
    }
}
