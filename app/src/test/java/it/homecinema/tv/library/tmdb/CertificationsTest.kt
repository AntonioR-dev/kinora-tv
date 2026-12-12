package it.homecinema.tv.library.tmdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CertificationsTest {
    @Test
    fun movieItalyBeforeUnitedStates() {
        assertEquals("T", Certifications.movie(mapOf("US" to listOf("PG" to 3), "IT" to listOf("T" to 3))))
    }

    @Test
    fun movieEmptyStringIgnored() {
        val m = mapOf("IT" to listOf("" to 3, "  " to 1), "US" to listOf("" to 2, "PG-13" to 3))
        assertEquals("PG-13", Certifications.movie(m))
    }

    @Test
    fun movieType3PreferredEvenIfNotFirst() {
        val m = mapOf("IT" to listOf("" to 1, "VM14" to 5, "T" to 3))
        assertEquals("T", Certifications.movie(m))
    }

    @Test
    fun movieWithoutType3TakesFirstNonEmpty() {
        val m = mapOf("IT" to listOf("" to 3, "VM14" to 5, "VM18" to 4))
        assertEquals("VM14", Certifications.movie(m))
    }

    @Test
    fun movieOtherCountriesDoNotCount() {
        assertNull(Certifications.movie(mapOf("DE" to listOf("12" to 3), "FR" to listOf("U" to 3))))
        assertNull(Certifications.movie(emptyMap()))
    }

    @Test
    fun movieValueShownWithoutSpaces() {
        assertEquals("VM14", Certifications.movie(mapOf("IT" to listOf(" VM14 " to 3))))
    }

    @Test
    fun showItalyThenUnitedStates() {
        assertEquals("VM14", Certifications.show(mapOf("US" to "TV-MA", "IT" to "VM14")))
        assertEquals("TV-MA", Certifications.show(mapOf("US" to "TV-MA", "IT" to "")))
        assertEquals("TV-14", Certifications.show(mapOf("US" to "TV-14", "DE" to "16")))
    }

    @Test
    fun showWithoutItalyOrUnitedStatesGivesNull() {
        assertNull(Certifications.show(mapOf("DE" to "16")))
        assertNull(Certifications.show(mapOf("IT" to " ", "US" to "")))
        assertNull(Certifications.show(emptyMap()))
    }
}
