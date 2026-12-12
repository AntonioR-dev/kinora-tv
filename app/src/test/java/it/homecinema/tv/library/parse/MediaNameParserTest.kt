package it.homecinema.tv.library.parse

import it.homecinema.tv.library.model.MediaKind
import it.homecinema.tv.library.model.ParsedName
import it.homecinema.tv.library.model.TitleFold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaNameParserTest {
    private val cy = 2026
    private fun file(n: String) = MediaNameParser.parseFile(n, cy)
    private fun folder(n: String) = MediaNameParser.parseFolder(n, cy)

    private fun assertMovie(p: ParsedName, title: String, year: Int?) {
        assertEquals(MediaKind.MOVIE, p.kind)
        assertEquals(title, p.title)
        assertEquals(year, p.year)
    }

    @Test fun aCompleteUnknown() {
        val p = file("A.Complete.Unknown.2024.iTA.ENG.AC3.1080p.BluRay.x265-GRP.mkv")
        assertMovie(p, "A Complete Unknown", 2024)
        assertFalse(p.yearConfident)
        assertMovie(folder("A Complete Unknown"), "A Complete Unknown", null)
    }

    @Test fun aliceInBorderland() {
        val f = folder("Alice.in.Borderland.S03.1080p.REPACK.ENG.ITA.JAP.H265-TheBlackKing")
        assertEquals(MediaKind.EPISODE, f.kind)
        assertEquals("Alice in Borderland", f.title)
        assertEquals(3, f.season)

        val e = file("Alice.in.Borderland.S03E01.1080p.REPACK.ENG.ITA.JAP.H265-TheBlackKing.mkv")
        assertEquals(MediaKind.EPISODE, e.kind)
        assertEquals("Alice in Borderland", e.title)
        assertEquals(3, e.season)
        assertEquals(1, e.episode)

        val bare = file("S03E01.mkv")
        assertEquals(MediaKind.EPISODE, bare.kind)
        assertEquals("", bare.title)
        assertEquals(3, bare.season)
        assertEquals(1, bare.episode)
    }

    @Test fun backToTheFutureTrilogy() {
        val a = file("Back.to.the.Future.1985.2160p.UHD.BluRay.x265.10bit.HDR.TrueHD.7.1.Atmos-MeM.mkv")
        assertMovie(a, "Back to the Future", 1985)
        assertMovie(file("Back.to.the.Future.Part.II.1989.2160p.UHD.BluRay.x265.10bit.HDR.DTS-MeM.mkv"), "Back to the Future Part II", 1989)
        assertMovie(file("Back.to.the.Future.Part.III.1990.2160p.UHD.BluRay.x265.10bit.HDR.DTS-MeM.mkv"), "Back to the Future Part III", 1990)
        val f = folder("Back.to.the.Future.The Ultimate Trilogy.2160p.UHD.BluRay.x265.10bit.HDR.DTS-MeM")
        assertEquals(MediaKind.MOVIE, f.kind)
        assertEquals("Back to the Future The Ultimate Trilogy", f.title)
    }

    @Test fun titlesWrittenInLowercase() {
        assertMovie(folder("black bag"), "Black bag", null)
        assertMovie(folder("contact"), "Contact", null)
        assertMovie(folder("citta di pianura"), "Citta di pianura", null)
        assertEquals(TitleFold.fold("Città di pianura"), TitleFold.fold(folder("citta di pianura").title))
        assertMovie(file("contact.mkv"), "Contact", null)
    }

    @Test fun bloodOfMyBlood() {
        val e = file("Outlander.Blood.of.My.Blood.S01E03.1080p.WEB-DL.mkv")
        assertEquals(MediaKind.EPISODE, e.kind)
        assertEquals("Outlander Blood of My Blood", e.title)
        assertMovie(folder("blood of my blood"), "Blood of my blood", null)
    }

    @Test fun crime101() {
        assertMovie(file("Crime.101.2025.1080p.WEB-DL.mkv"), "Crime 101", 2025)
        assertMovie(folder("crime 101"), "Crime 101", null)
        assertMovie(file("crime 101.mkv"), "Crime 101", null)
    }

    @Test fun itTheMovie() {
        val a = file("It.2017.iTA.ENG.1080p.mkv")
        assertMovie(a, "It", 2017)
        assertMovie(file("It (2017).mkv"), "It", 2017)
        assertTrue(file("It (2017).mkv").yearConfident)
        assertMovie(folder("It (2017)"), "It", 2017)
    }

    @Test fun ocean8() {
        assertMovie(file("Ocean's.8.2018.1080p.mkv"), "Ocean's 8", 2018)
        assertMovie(folder("Ocean's 8"), "Ocean's 8", null)
        assertMovie(file("Ocean’s.8.2018.1080p.mkv"), "Ocean's 8", 2018)
    }

    @Test fun numericTitles() {
        assertMovie(file("1917.2019.mkv"), "1917", 2019)
        assertMovie(file("1917.mkv"), "1917", null)
        assertMovie(file("2012.mkv"), "2012", null)
        assertMovie(file("1984.mkv"), "1984", null)
        val odyssey = file("2001 A Space Odyssey.mkv")
        assertMovie(odyssey, "2001 A Space Odyssey", 2001)
        assertMovie(file("Class of 1999.mkv"), "Class of", 1999)
        assertMovie(file("Blade Runner 2049.mkv"), "Blade Runner 2049", null)
        assertMovie(file("Blade.Runner.2049.2017.1080p.mkv"), "Blade Runner 2049", 2017)
        assertMovie(file("Paris Police 1900.mkv"), "Paris Police 1900", null)
    }

    @Test fun episodesAndMoviesAreNotMixedUp() {
        assertEquals(MediaKind.MOVIE, file("Death Race 2000.mkv").kind)
        assertEquals(MediaKind.MOVIE, file("1408 (2007).mkv").kind)
        assertEquals(MediaKind.MOVIE, file("Chambre 1408 (2007) MULTi VFF 2160p 10bit DV HDR BluRay x265 DTS 5.1-XANDER.mkv").kind)
        assertEquals(MediaKind.MOVIE, file("2 Guns (2013) Hybrid Multi VFF 2160p 10 bits 4KLight HDR Bluray DDP5.1 X265.mkv").kind)
        assertEquals(MediaKind.MOVIE, file("Movie.CD1.avi").kind)
    }

    @Test fun doubleEpisode() {
        val p = file("Show.S01E01E02.mkv")
        assertEquals(MediaKind.EPISODE, p.kind)
        assertEquals("Show", p.title)
        assertEquals(1, p.episode)
        assertEquals(2, p.episodeEnd)
    }

    @Test fun showWithYearInTheName() {
        val a = file("The 100 (2014) S01E01.mkv")
        assertEquals("The 100", a.title)
        assertEquals(2014, a.year)
        assertTrue(a.yearConfident)
        val b = file("The.100.2014.S01E01.mkv")
        assertEquals("The 100", b.title)
        assertEquals(2014, b.year)
        assertFalse(b.yearConfident)
        assertEquals("1923", file("1923.S01E01.mkv").title)
        val c = file("1923 (2022) S01E01.mkv")
        assertEquals("1923", c.title)
        assertEquals(2022, c.year)
        assertEquals("9-1-1", file("9-1-1 (2018) S01E01.mkv").title)
        assertEquals("OVNI(s)", file("OVNI(s).S01E06.FRENCH.1080p.BluRay.x264.DTS-HDMA.5.1.mkv").title)
        assertEquals("Paris Police 1900", file("Paris_Police_1900-S01E01-Épisode_1-720p-AVC-EAC3-5.1.mkv").title)
        assertEquals("Zorro", file("Zorro.(FR).2024.S01E01.TRUEFRENCH.1080p.WEB.EAC3.H265-FW.mkv").title)
        assertEquals(2024, file("Zorro.(FR).2024.S01E01.TRUEFRENCH.1080p.WEB.EAC3.H265-FW.mkv").year)
    }

    @Test fun explicitTmdbId() {
        val a = file("Inception (2010) {tmdb-27205}.mkv")
        assertMovie(a, "Inception", 2010)
        assertEquals(27205, a.tmdbId)
        val b = folder("Inception [tmdbid-27205]")
        assertMovie(b, "Inception", null)
        assertEquals(27205, b.tmdbId)
        val c = file("Dark.S01E01 {TMDB-70523}.mkv")
        assertEquals(70523, c.tmdbId)
        assertEquals("Dark", c.title)
        assertNull(file("Inception (2010).mkv").tmdbId)
        assertMovie(folder("Alien [imdbid-tt0078748]"), "Alien", null)
    }

    @Test fun leadingNumberingInMovies() {
        assertMovie(file("100. Toy Story 3 (2010).mp4"), "Toy Story 3", 2010)
        assertMovie(file("1-Le petit monde de Don CAMILLO.avi"), "Le petit monde de Don CAMILLO", null)
        assertMovie(file("19-LES.101.DALMATIENS.mkv"), "LES 101 DALMATIENS", null)
        assertMovie(file("300 (2007) MULTi VFF 2160p 10bit 4KLight HDR BluRay AC3 5.1 x265-QTZ.mkv"), "300", 2007)
    }

    @Test fun seasonFolderAsEpisode() {
        val p = folder("Stagione 2")
        assertEquals(MediaKind.EPISODE, p.kind)
        assertEquals("", p.title)
        assertEquals(2, p.season)
        val d = folder("Doctor Who Classic (1963)")
        assertMovie(d, "Doctor Who Classic", 1963)
    }
}
