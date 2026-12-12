package it.homecinema.tv.ui.catalog

import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class FormatsTest {
    private lateinit var savedLocale: Locale

    // rating() uses the default locale, so pin it to keep the test deterministic.
    @Before fun pinLocale() {
        savedLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After fun restoreLocale() {
        Locale.setDefault(savedLocale)
    }

    @Test fun runtime() {
        assertEquals("1 h 34 min", Formats.runtime(94))
        assertEquals("48 min", Formats.runtime(48))
        assertEquals("2 h", Formats.runtime(120))
        assertEquals("1 h", Formats.runtime(60))
        assertEquals("0 min", Formats.runtime(-3))
    }

    @Test fun rating() {
        assertEquals("6.4", Formats.rating(6.4))
        assertEquals("7.0", Formats.rating(7.0))
        assertEquals("8.3", Formats.rating(8.25))
        Locale.setDefault(Locale.ITALY)
        assertEquals("6,4", Formats.rating(6.4))
    }

    @Test fun episodeCode() {
        assertEquals("S01 E05", Formats.code(1, 5))
        assertEquals("S10 E123", Formats.code(10, 123))
        assertEquals("S00 E01", Formats.code(0, 1))
        assertEquals("S01", Formats.code(1, null))
    }

    @Test fun shortCode() {
        assertEquals("S1 E3", Formats.shortCode(1, 3))
        assertEquals("S2", Formats.shortCode(2, null))
    }
}
