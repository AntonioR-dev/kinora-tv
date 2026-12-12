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
        assertEquals("1 h 34 min", Formats.runtime(94, EN_FORMATS))
        assertEquals("48 min", Formats.runtime(48, EN_FORMATS))
        assertEquals("2 h", Formats.runtime(120, EN_FORMATS))
        assertEquals("1 h", Formats.runtime(60, EN_FORMATS))
        assertEquals("0 min", Formats.runtime(-3, EN_FORMATS))
    }

    @Test fun rating() {
        assertEquals("6.4", Formats.rating(6.4))
        assertEquals("7.0", Formats.rating(7.0))
        assertEquals("8.3", Formats.rating(8.25))
        Locale.setDefault(Locale.ITALY)
        assertEquals("6,4", Formats.rating(6.4))
    }

    @Test fun episodeCode() {
        assertEquals("S01 E05", Formats.code(1, 5, EN_FORMATS))
        assertEquals("S10 E123", Formats.code(10, 123, EN_FORMATS))
        assertEquals("S00 E01", Formats.code(0, 1, EN_FORMATS))
        assertEquals("S01", Formats.code(1, null, EN_FORMATS))
    }

    @Test fun shortCode() {
        assertEquals("S1 E3", Formats.shortCode(1, 3, EN_FORMATS))
        assertEquals("S2", Formats.shortCode(2, null, EN_FORMATS))
    }

    @Test fun digitsStayAsciiWithAnArabicDefaultLocale() {
        val saved = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("ar"))
            assertEquals("1 h 34 min", Formats.runtime(94, EN_FORMATS))
            assertEquals("S01 E05", Formats.code(1, 5, EN_FORMATS))
            assertEquals("S1 E3", Formats.shortCode(1, 3, EN_FORMATS))
        } finally {
            java.util.Locale.setDefault(saved)
        }
    }
}
