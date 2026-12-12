package it.homecinema.tv.library.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TitleFoldTest {
    @Test fun accentsAreStripped() {
        assertEquals("citta di pianura", TitleFold.fold("Città di pianura"))
        assertEquals("citta di pianura", TitleFold.fold("citta di pianura"))
        assertEquals("amelie", TitleFold.fold("Amélie"))
        assertEquals("uber", TitleFold.fold("Über"))
    }

    @Test fun alreadyDecomposedAccentsEqualPrecomposedOnes() {
        assertEquals("citta", TitleFold.fold("Città"))
    }

    @Test fun punctuationSeparatesWords() {
        assertEquals("ocean s 8", TitleFold.fold("Ocean's 8"))
        assertEquals("ocean s 8", TitleFold.fold("Ocean’s 8"))
        assertEquals("e t", TitleFold.fold("E.T."))
        assertEquals("outlander blood of my blood", TitleFold.fold("Outlander: Blood of My Blood"))
        assertEquals("a b", TitleFold.fold("a-b"))
    }

    @Test fun multipleSpacesAndLeadingTrailingAreCollapsed() {
        assertEquals("a b c", TitleFold.fold("  a   b \t c  "))
        assertEquals("a b", TitleFold.fold("...a!!!b..."))
    }

    @Test fun digitsUppercaseAndEmpty() {
        assertEquals("blade runner 2049", TitleFold.fold("BLADE RUNNER 2049"))
        assertEquals("1917", TitleFold.fold("1917"))
        assertEquals("", TitleFold.fold(""))
        assertEquals("", TitleFold.fold(" ... "))
    }

    @Test fun foldIsIdempotent() {
        val once = TitleFold.fold("Città, di: pianura!")
        assertEquals(once, TitleFold.fold(once))
    }
}

class LibraryKeysTest {
    @Test fun movieWithoutIdWithYear() {
        assertEquals("m:citta di pianura:2024", LibraryKeys.movie("Città di pianura", 2024))
    }

    @Test fun movieWithoutIdWithoutYear() {
        assertEquals("m:contact:", LibraryKeys.movie("Contact", null))
    }

    @Test fun movieWithIdIgnoresTitleAndYear() {
        assertEquals("m:tmdb:123", LibraryKeys.movie("Anything", 1999, 123))
        assertEquals("m:tmdb:123", LibraryKeys.movie("Other", null, 123))
    }

    @Test fun differentYearGivesDifferentKeys() {
        assertNotEquals(LibraryKeys.movie("Dune", 1984), LibraryKeys.movie("Dune", 2021))
    }

    @Test fun showWithoutIdAndWithId() {
        assertEquals("s:blood of my blood", LibraryKeys.show("Blood of My Blood"))
        assertEquals("s:tmdb:77", LibraryKeys.show("Blood of My Blood", 77))
    }

    @Test fun minorSpellingDifferencesGiveTheSameKey() {
        assertEquals(LibraryKeys.show("Alice in Borderland"), LibraryKeys.show("alice.in.borderland".replace('.', ' ')))
        assertEquals(LibraryKeys.movie("Città di pianura", null), LibraryKeys.movie("citta di  pianura", null))
    }
}
