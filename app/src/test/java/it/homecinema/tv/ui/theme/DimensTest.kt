package it.homecinema.tv.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DimensTest {
    @Test
    fun innerHeightIsChromeMinusInsets() {
        assertEquals(ChromeHeight - ChromeInset * 2, ChromeInnerHeight)
    }

    @Test
    fun homeColumnStaysAt540() {
        assertEquals(8.dp, TopBandHeight - ChromeHeight)
        assertEquals(540.dp, 27.dp + TopBandHeight + 25.dp + 184.dp + 10.dp + 250.dp)
    }

    @Test
    fun chromeFitsInTopBand() {
        assertTrue(ChromeHeight <= TopBandHeight)
    }

    @Test
    fun actionsAreAtLeastAsTallAsTabs() {
        assertTrue(ActionHeight >= ChromeInnerHeight)
    }

    @Test
    fun castSpacerKeepsItsY() {
        assertEquals(64.dp, 56.dp + (48.dp - ActionHeight))
    }
}
