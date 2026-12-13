package it.homecinema.tv.ui.home

import it.homecinema.tv.ui.home.RowFocus.RowItemCenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RowFocusTest {

    private fun item(i: Int, c: Float, w: Float = 100f) = RowItemCenter(i, c, w)

    @Test fun emptyIsNull() {
        assertNull(RowFocus.nearestIndexByCenter(10f, emptyList()))
    }

    @Test fun singleItem() {
        assertEquals(0, RowFocus.nearestIndexByCenter(900f, listOf(item(0, 100f))))
    }

    @Test fun directlyAbove() {
        val items = listOf(item(0, 100f), item(1, 250f), item(2, 400f))
        assertEquals(1, RowFocus.nearestIndexByCenter(270f, items))
    }

    @Test fun tieGoesToLowerIndex() {
        val items = listOf(item(0, 100f, 10f), item(1, 300f, 10f))
        assertEquals(0, RowFocus.nearestIndexByCenter(200f, items))
    }

    @Test fun offScreenNearerIgnored() {
        val items = listOf(item(0, -50f, 10f), item(1, 200f, 10f))
        assertEquals(1, RowFocus.nearestIndexByCenter(0f, items, 0f, 960f))
    }

    @Test fun allOffScreenFallsBackToNearest() {
        val items = listOf(item(0, -500f, 10f), item(1, -100f, 10f))
        assertEquals(1, RowFocus.nearestIndexByCenter(0f, items, 0f, 960f))
    }

    @Test fun containmentBeatsNearerCentre() {
        val items = listOf(item(0, 100f, 200f), item(1, 260f, 40f))
        assertEquals(0, RowFocus.nearestIndexByCenter(190f, items))
    }

    @Test fun differentWidths() {
        // Wide tiles 198 dp, Continue 208 dp, posters 112 dp; gap 20, start pad 48 (px = dp).
        val wide = RowFocus.rowItemCenters(10, 0, 0, 198f, 20f, 48f)
        val cont = RowFocus.rowItemCenters(10, 0, 0, 208f, 20f, 48f)
        val posters = RowFocus.rowItemCenters(20, 0, 0, 112f, 20f, 48f)
        assertEquals(147f, wide[0].centerX, 0.01f)
        assertEquals(152f, cont[0].centerX, 0.01f)
        assertEquals(380f, cont[1].centerX, 0.01f)
        assertEquals(0, RowFocus.nearestIndexByCenter(wide[0].centerX, cont))
        assertEquals(801f, wide[3].centerX, 0.01f)
        assertEquals(608f, cont[2].centerX, 0.01f)
        assertEquals(836f, cont[3].centerX, 0.01f)
        assertEquals(3, RowFocus.nearestIndexByCenter(wide[3].centerX, cont))
        assertEquals(104f, posters[0].centerX, 0.01f)
        assertEquals(5, RowFocus.nearestIndexByCenter(wide[3].centerX, posters))
    }

    @Test fun rowItemCenters() {
        val start = RowFocus.rowItemCenters(5, 0, 0, 198f, 20f, 48f)
        assertEquals(147f, start[0].centerX, 0.01f)
        val scrolled = RowFocus.rowItemCenters(5, 3, 50, 198f, 20f, 48f)
        assertEquals(97f, scrolled[3].centerX, 0.01f)
        assertEquals(-121f, scrolled[2].centerX, 0.01f)
    }

    @Test fun minimalScroll() {
        assertEquals(0f, RowFocus.minimalScroll(100f, 200f, 960f), 0f)
        assertEquals(-40f, RowFocus.minimalScroll(-40f, 200f, 960f), 0f)
        assertEquals(40f, RowFocus.minimalScroll(800f, 200f, 960f), 0f)
        assertEquals(10f, RowFocus.minimalScroll(10f, 1200f, 960f), 0f)
        assertEquals(-10f, RowFocus.minimalScroll(-10f, 1200f, 960f), 0f)
    }

    @Test fun readmeRegression() {
        // Origin: Shows row scrolled (first 3, offset 50); destination: Movies row at index 0 / offset 0.
        val origin = RowFocus.rowItemCenters(10, 3, 50, 198f, 20f, 48f)[3].centerX // 97
        val dest = RowFocus.rowItemCenters(10, 0, 0, 198f, 20f, 48f)
        assertEquals(0, RowFocus.nearestIndexByCenter(origin, dest, 48f, 912f))
    }

    @Test fun originInGapPicksNearest() {
        // Cards 0..100 and 120..220: origin 108 is in the gap, nearer to the first.
        val items = listOf(item(0, 50f), item(1, 170f))
        assertEquals(0, RowFocus.nearestIndexByCenter(108f, items))
        assertEquals(1, RowFocus.nearestIndexByCenter(112f, items))
    }

    @Test fun centreOnViewportBoundaryCounts() {
        val items = listOf(item(0, 48f, 10f), item(1, 200f, 10f))
        assertEquals(0, RowFocus.nearestIndexByCenter(40f, items, 48f, 912f))
    }

    @Test fun zeroWidthViewportFallsBackToAll() {
        val items = listOf(item(0, 100f, 10f), item(1, 300f, 10f))
        assertEquals(1, RowFocus.nearestIndexByCenter(290f, items, 48f, -48f))
    }

    @Test fun paddingExcludesCardsInTheMargin() {
        val items = listOf(item(0, 20f, 10f), item(1, 300f, 10f))
        assertEquals(1, RowFocus.nearestIndexByCenter(0f, items, 48f, 912f))
    }

    @Test fun minimalScrollWithPadding() {
        assertEquals(0f, RowFocus.minimalScroll(48f, 200f, 960f, 48f), 0f)
        assertEquals(-8f, RowFocus.minimalScroll(40f, 200f, 960f, 48f), 0f)
        assertEquals(8f, RowFocus.minimalScroll(720f, 200f, 960f, 48f), 0f)
        assertEquals(2f, RowFocus.minimalScroll(50f, 1000f, 960f, 48f), 0f)
    }
}
