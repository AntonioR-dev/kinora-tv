package it.homecinema.tv.library.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NameCleanerTest {
    private val cy = 2026

    @Test fun extensionOnlyIfVideo() {
        assertEquals("Film", NameCleaner.stripExtension("Film.mkv"))
        assertEquals("Film.2020", NameCleaner.stripExtension("Film.2020.MP4"))
        assertEquals("E.T.", NameCleaner.stripExtension("E.T."))
        assertEquals("Film", NameCleaner.stripExtension("Film"))
    }

    @Test fun leadingNumbering() {
        assertEquals("Film", NameCleaner.removeLeadingNumbering("1. Film"))
        assertEquals("Toy Story 3 (2010)", NameCleaner.removeLeadingNumbering("100. Toy Story 3 (2010)"))
        assertEquals("Film", NameCleaner.removeLeadingNumbering("2) Film"))
        // more than 3 digits, or digits that are part of the title, stay
        assertEquals("1984", NameCleaner.removeLeadingNumbering("1984"))
        assertEquals("13.Years", NameCleaner.removeLeadingNumbering("13.Years"))
        assertEquals("300 (2007)", NameCleaner.removeLeadingNumbering("300 (2007)"))
        assertEquals("12 Years a Slave", NameCleaner.removeLeadingNumbering("12 Years a Slave"))
        assertEquals("9-1-1", NameCleaner.removeLeadingNumbering("9-1-1"))
    }

    @Test fun dashNumberingOnlyForMovies() {
        assertEquals("Le petit monde", NameCleaner.removeLeadingNumberingDash("1-Le petit monde"))
        assertEquals("LES.101.DALMATIENS", NameCleaner.removeLeadingNumberingDash("19-LES.101.DALMATIENS"))
        assertEquals("La Cuisine", NameCleaner.removeLeadingNumberingDash("22-La Cuisine"))
        assertEquals("2001 A Space Odyssey", NameCleaner.removeLeadingNumberingDash("2001 A Space Odyssey"))
    }

    @Test fun cutAtFirstTag() {
        assertEquals("A.Complete.Unknown.2024", NameCleaner.cutAtGarbage("A.Complete.Unknown.2024.iTA.ENG.AC3.1080p"))
        assertEquals("Film Name", NameCleaner.cutAtGarbage("Film Name 1080p BluRay x265-GRP"))
        assertEquals("Movie", NameCleaner.cutAtGarbage("Movie.CD1"))
        assertEquals("Amadeus Theatrical", NameCleaner.cutAtGarbage("Amadeus Theatrical Multi VFI 2160p"))
        assertEquals("No tags here", NameCleaner.cutAtGarbage("No tags here"))
    }

    @Test fun recentItalianTags() {
        for (tag in listOf("ITA", "iTA", "SUBITA", "SUB-ITA", "JAP", "AMZN", "NF", "WEB-DL", "WEBDL", "WEBRip", "DDP5.1", "DDP 5.1", "10bit", "H265", "H.265", "HDR10Plus", "DTS-HD", "REMUX", "UHD", "2160p", "REPACK", "PROPER", "iNTERNAL", "DoVi", "DV", "ac3", "AC3", "eac3", "dd5.1", "aac2.0")) {
            assertEquals("tag $tag", "Titolo", NameCleaner.cutAtGarbage("Titolo $tag resto"))
        }
    }

    @Test fun tagsThatAreTitleWordsDoNotCut() {
        // Exact case: "It", "Real", "Complete" are not tags; the first word never is.
        assertEquals("IT 2017", NameCleaner.cutAtGarbage("IT 2017 iTA"))
        assertEquals("IT", NameCleaner.cutAtGarbage("IT iTA"))
        assertEquals("It 2017", NameCleaner.cutAtGarbage("It 2017 iTA ENG"))
        assertEquals("A Complete Unknown", NameCleaner.cutAtGarbage("A Complete Unknown"))
        assertEquals("Real Steel", NameCleaner.cutAtGarbage("Real Steel"))
        assertEquals("Ocean's 8", NameCleaner.cutAtGarbage("Ocean's 8"))
        assertEquals("Ocean's 8 2018", NameCleaner.cutAtGarbage("Ocean's 8 2018 1080p"))
        assertEquals("Back to the Future Part II 1989", NameCleaner.cutAtGarbage("Back to the Future Part II 1989 2160p"))
    }

    @Test fun separators() {
        assertEquals("A Complete Unknown", NameCleaner.normalizeSeparators("A.Complete.Unknown"))
        assertEquals("Blade Runner", NameCleaner.normalizeSeparators("Blade_Runner"))
        assertEquals("ET", NameCleaner.normalizeSeparators("E.T."))
        assertEquals("Ocean's 8", NameCleaner.normalizeSeparators("Ocean’s.8"))
        assertEquals("Spider-Man 2", NameCleaner.normalizeSeparators("Spider-Man.2"))
        assertEquals("Paris Police 1900", NameCleaner.normalizeSeparators("Paris_Police_1900-"))
        assertEquals("Doctor Who", NameCleaner.normalizeSeparators("Doctor Who - "))
        assertEquals("9-1-1", NameCleaner.normalizeSeparators("9-1-1"))
    }

    @Test fun yearInBracketsIsConfident() {
        val r = NameCleaner.extractYear("Titanic (2001)", cy)
        assertEquals("Titanic", r.title)
        assertEquals(2001, r.year)
        assertTrue(r.confident)
        assertFalse(r.yearAtStart)

        val r2 = NameCleaner.extractYear("2012 (2009) MULTi TrueFrench 1080p HDLight x264.GHT", cy)
        assertEquals("2012", r2.title)
        assertEquals(2009, r2.year)
        assertTrue(r2.confident)
    }

    @Test fun unconfidentYearSearchedFromTheRight() {
        val r = NameCleaner.extractYear("A.Complete.Unknown.2024.iTA.ENG.AC3.1080p", cy)
        assertEquals("A Complete Unknown", r.title)
        assertEquals(2024, r.year)
        assertFalse(r.confident)

        val r2 = NameCleaner.extractYear("Blade.Runner.2049.2017.1080p", cy)
        assertEquals("Blade Runner 2049", r2.title)
        assertEquals(2017, r2.year)
    }

    @Test fun yearAfterTheTagsIsStillFound() {
        val r = NameCleaner.extractYear("Film.Name.iTA.2019.1080p", cy)
        assertEquals("Film Name", r.title)
        assertEquals(2019, r.year)
        assertFalse(r.confident)
    }

    @Test fun invalidYearStaysInTheTitle() {
        val r = NameCleaner.extractYear("Blade Runner 2049", cy)
        assertEquals("Blade Runner 2049", r.title)
        assertNull(r.year)
        val r2 = NameCleaner.extractYear("Paris Police 1900", cy)
        assertEquals("Paris Police 1900", r2.title)
        assertNull(r2.year)
        val r3 = NameCleaner.extractYear("1408", cy)
        assertEquals("1408", r3.title)
        assertNull(r3.year)
    }

    @Test fun currentYearPlusOneIsValid() {
        assertEquals(2027, NameCleaner.extractYear("Futuro 2027", cy).year)
        assertNull(NameCleaner.extractYear("Futuro 2028", cy).year)
        assertEquals(2026, NameCleaner.extractYear("Over your dead body (2026)", cy).year)
    }

    @Test fun yearAtStartWithRemainderOrNumericTitle() {
        val r = NameCleaner.extractYear("2001 A Space Odyssey", cy)
        assertEquals("2001 A Space Odyssey", r.title)
        assertEquals(2001, r.year)
        assertTrue(r.yearAtStart)

        val r2 = NameCleaner.extractYear("1917", cy)
        assertEquals("1917", r2.title)
        assertNull(r2.year)
        assertFalse(r2.yearAtStart)

        val r3 = NameCleaner.extractYear("1917.2019.2160p.HDR10Plus.BluRay.8CH.x265.HEVC-PSA", cy)
        assertEquals("1917", r3.title)
        assertEquals(2019, r3.year)

        val r4 = NameCleaner.extractYear("2012", cy)
        assertEquals("2012", r4.title)
        assertNull(r4.year)
    }

    @Test fun trailingYearOfTheTitle() {
        val r = NameCleaner.extractYear("Class of 1999", cy)
        assertEquals("Class of", r.title)
        assertEquals(1999, r.year)
        val r2 = NameCleaner.extractYear("Death Race 2000", cy)
        assertEquals("Death Race", r2.title)
        assertEquals(2000, r2.year)
    }

    @Test fun detachedBracketGroupsAreRemoved() {
        val r = NameCleaner.extractYear("1933 La soupe au canard (Duck Soup)", cy)
        assertEquals("1933 La soupe au canard", r.title)
        assertEquals(1933, r.year)
        assertEquals("OVNI(s)", NameCleaner.extractYear("OVNI(s)", cy).title)
        assertEquals("Film", NameCleaner.extractYear("[Gruppo] Film 1080p", cy).title)
    }

    @Test fun displayTitle() {
        assertEquals("Black bag", NameCleaner.displayTitle("black bag"))
        assertEquals("Citta di pianura", NameCleaner.displayTitle("citta di pianura"))
        assertEquals("Le petit monde de Don CAMILLO", NameCleaner.displayTitle("Le petit monde de Don CAMILLO"))
        assertEquals("1984", NameCleaner.displayTitle("1984"))
        assertEquals("", NameCleaner.displayTitle(""))
    }
}
