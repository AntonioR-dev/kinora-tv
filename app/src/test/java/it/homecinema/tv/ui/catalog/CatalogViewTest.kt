package it.homecinema.tv.ui.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogViewTest {

    @Test fun viewCycle() {
        assertEquals(CatalogView.GRID, CatalogView.LIST.next())
        assertEquals(CatalogView.WIDE, CatalogView.GRID.next())
        assertEquals(CatalogView.LIST, CatalogView.WIDE.next())
    }

    @Test fun savedViewBeatsTheLegacyPreference() {
        for (view in CatalogView.entries) {
            for (legacy in listOf(null, true, false)) {
                assertEquals("${view.name}/$legacy", view, CatalogView.resolve(view.name, legacy))
            }
        }
    }

    @Test fun withoutSavedViewTheLegacyPreferenceIsUsed() {
        assertEquals(CatalogView.LIST, CatalogView.resolve(null, true))
        assertEquals(CatalogView.GRID, CatalogView.resolve(null, false))
        assertEquals(CatalogView.GRID, CatalogView.resolve(null, null))
    }

    @Test fun invalidSavedValueCountsAsAbsent() {
        for (junk in listOf("", "list", "TILES", " GRID")) {
            assertEquals(CatalogView.LIST, CatalogView.resolve(junk, true))
            assertEquals(CatalogView.GRID, CatalogView.resolve(junk, false))
            assertEquals(CatalogView.GRID, CatalogView.resolve(junk, null))
        }
    }
}
