package it.homecinema.tv.library.parse

import it.homecinema.tv.library.model.LibraryKeys
import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.library.model.ScannedFile
import it.homecinema.tv.library.model.TitleFold
import it.homecinema.tv.library.model.TopEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderClassifierTest {
    private val cy = 2026
    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024

    /** File inside [dirs] (from the unit downwards): path "/film/<dirs>/<name>". */
    private fun f(dirs: List<String>, name: String, size: Long = 2 * gb) =
        ScannedFile("/film/" + (dirs + name).joinToString("/"), name, size, 0L, dirs)

    private fun top(name: String, vararg files: ScannedFile) = TopEntry(name, "/film/$name", true, files.toList())
    private fun topFile(name: String, size: Long = 2 * gb): TopEntry {
        val file = f(emptyList(), name, size)
        return TopEntry(name, file.path, false, listOf(file))
    }

    private fun classify(vararg e: TopEntry) = FolderClassifier.classify(e.toList(), cy)
    private fun movies(r: List<Recognized>) = r.filterIsInstance<Recognized.Movie>()
    private fun shows(r: List<Recognized>) = r.filterIsInstance<Recognized.Show>()

    // ---- table §3.3 ----------------------------------------------------------------------------------

    @Test fun aCompleteUnknown() {
        val d = "A Complete Unknown"
        val file = f(listOf(d), "A.Complete.Unknown.2024.iTA.ENG.AC3.1080p.BluRay.x265-GRP.mkv")
        val r = classify(top(d, file))
        val m = movies(r).single()
        assertEquals("A Complete Unknown", m.title)
        assertEquals(2024, m.year)
        assertEquals(LibraryKeys.movie("A Complete Unknown", 2024), m.key)
        assertSame(file, m.files.single())
        assertTrue(shows(r).isEmpty())
    }

    @Test fun aliceInBorderlandWithNamedEpisodes() {
        val d = "Alice.in.Borderland.S03.1080p.REPACK.ENG.ITA.JAP.H265-TheBlackKing"
        val r = classify(
            top(
                d,
                f(listOf(d), "Alice.in.Borderland.S03E01.1080p.REPACK.ENG.ITA.JAP.H265-TheBlackKing.mkv"),
                f(listOf(d), "Alice.in.Borderland.S03E02.1080p.REPACK.ENG.ITA.JAP.H265-TheBlackKing.mkv"),
                f(listOf(d), "Alice.in.Borderland.S03E03.1080p.REPACK.ENG.ITA.JAP.H265-TheBlackKing.mkv"),
            ),
        )
        val s = shows(r).single()
        assertTrue(movies(r).isEmpty())
        assertEquals("Alice in Borderland", s.title)
        assertEquals(LibraryKeys.show("Alice in Borderland"), s.key)
        assertEquals(listOf(3, 3, 3), s.episodes.map { it.season })
        assertEquals(listOf(1, 2, 3), s.episodes.map { it.episode })
    }

    @Test fun aliceInBorderlandWithFilesOnlySxxExxOrOnlyNumber() {
        val d = "Alice.in.Borderland.S03.1080p.REPACK.ENG.ITA.JAP.H265-TheBlackKing"
        val r = classify(top(d, f(listOf(d), "S03E01.mkv"), f(listOf(d), "02.mkv"), f(listOf(d), "Episodio 3.mkv")))
        val s = shows(r).single()
        assertEquals("Alice in Borderland", s.title)
        assertEquals(listOf(3, 3, 3), s.episodes.map { it.season })
        assertEquals(listOf(1, 2, 3), s.episodes.map { it.episode })
    }

    @Test fun backToTheFutureTrilogy() {
        val d = "Back.to.the.Future.The Ultimate Trilogy.2160p.UHD.BluRay.x265.10bit.HDR.DTS-MeM"
        val r = classify(
            top(
                d,
                f(listOf(d), "Back.to.the.Future.1985.2160p.UHD.BluRay.x265.10bit.HDR.TrueHD.7.1.Atmos-MeM.mkv"),
                f(listOf(d), "Back.to.the.Future.Part.II.1989.2160p.UHD.BluRay.x265.10bit.HDR.DTS-MeM.mkv"),
                f(listOf(d), "Back.to.the.Future.Part.III.1990.2160p.UHD.BluRay.x265.10bit.HDR.DTS-MeM.mkv"),
            ),
        )
        val ms = movies(r)
        assertEquals(3, ms.size)
        assertEquals(
            setOf("Back to the Future" to 1985, "Back to the Future Part II" to 1989, "Back to the Future Part III" to 1990),
            ms.map { it.title to it.year }.toSet(),
        )
        assertTrue(ms.all { it.files.size == 1 })
        assertEquals(3, ms.map { it.key }.distinct().size)
    }

    @Test fun blackBag() {
        val m = movies(classify(top("black bag", f(listOf("black bag"), "black.bag.mkv")))).single()
        assertEquals("Black bag", m.title)
        assertNull(m.year)
        assertEquals("m:black bag:", m.key)
    }

    @Test fun bloodOfMyBloodWithAlternativeTitleFromTheFiles() {
        val d = "blood of my blood"
        val r = classify(
            top(
                d,
                f(listOf(d), "Outlander.Blood.of.My.Blood.S01E01.1080p.mkv"),
                f(listOf(d), "Outlander.Blood.of.My.Blood.S01E02.1080p.mkv"),
            ),
        )
        val s = shows(r).single()
        assertEquals("Blood of my blood", s.title)
        assertEquals(listOf("Outlander Blood of My Blood"), s.altTitles)
        assertEquals(2, s.episodes.size)
    }

    @Test fun cittaDiPianuraMatchesWithAccents() {
        val m = movies(classify(top("citta di pianura", f(listOf("citta di pianura"), "citta di pianura.mkv")))).single()
        assertEquals("Citta di pianura", m.title)
        assertNull(m.year)
        assertEquals(TitleFold.fold("Città di pianura"), TitleFold.fold(m.title))
        assertEquals(LibraryKeys.movie("Città di pianura", null), m.key)
    }

    @Test fun contact() {
        val m = movies(classify(top("contact", f(listOf("contact"), "contact.mkv")))).single()
        assertEquals("Contact", m.title)
        assertNull(m.year)
    }

    @Test fun crime101IsAMovieNotAnEpisode() {
        val r = classify(top("crime 101", f(listOf("crime 101"), "Crime.101.2025.1080p.WEB-DL.mkv")))
        assertTrue(shows(r).isEmpty())
        val m = movies(r).single()
        assertEquals("Crime 101", m.title)
        assertEquals(2025, m.year)
        val noYear = classify(top("crime 101", f(listOf("crime 101"), "crime 101.mkv")))
        assertEquals("Crime 101", movies(noYear).single().title)
        assertTrue(shows(noYear).isEmpty())
    }

    @Test fun itWithYear() {
        val a = movies(classify(top("It.2017.iTA.ENG.1080p", f(listOf("It.2017.iTA.ENG.1080p"), "It.2017.iTA.ENG.1080p.mkv")))).single()
        assertEquals("It", a.title)
        assertEquals(2017, a.year)
        val b = movies(classify(topFile("It (2017).mkv"))).single()
        assertEquals("It", b.title)
        assertEquals(2017, b.year)
    }

    @Test fun ocean8() {
        val m = movies(classify(topFile("Ocean's.8.2018.1080p.mkv"))).single()
        assertEquals("Ocean's 8", m.title)
        assertEquals(2018, m.year)
        assertEquals("m:ocean s 8:2018", m.key)
    }

    @Test fun numericTitles() {
        val r = classify(
            topFile("1917.2019.mkv"),
            topFile("2001 A Space Odyssey.mkv"),
            topFile("Class of 1999.mkv"),
            topFile("Blade Runner 2049.mkv"),
        )
        val byTitle = movies(r).associateBy { it.title }
        assertEquals(2019, byTitle.getValue("1917").year)
        assertEquals(2001, byTitle.getValue("2001 A Space Odyssey").year)
        assertEquals(1999, byTitle.getValue("Class of").year)
        assertNull(byTitle.getValue("Blade Runner 2049").year)
        assertTrue(shows(r).isEmpty())
    }

    @Test fun doubleEpisodeInTheFile() {
        val d = "Show"
        val r = classify(top(d, f(listOf(d), "Show.S01E01E02.mkv"), f(listOf(d), "Show.S01E03.mkv")))
        val s = shows(r).single()
        assertEquals(1, s.episodes[0].episode)
        assertEquals(2, s.episodes[0].episodeEnd)
        assertEquals(3, s.episodes[1].episode)
        assertNull(s.episodes[1].episodeEnd)
    }

    @Test fun seasonFolderWithNumberedEpisode() {
        val r = classify(top("Serie X", f(listOf("Serie X", "Stagione 1"), "Episodio 3.mkv")))
        val s = shows(r).single()
        assertTrue(movies(r).isEmpty())
        assertEquals("Serie X", s.title)
        assertEquals(1, s.episodes.single().season)
        assertEquals(3, s.episodes.single().episode)
    }

    @Test fun cd1AndCd2InTheSameFolderAreOneMovie() {
        val d = "Movie"
        val r = classify(top(d, f(listOf(d), "Movie.CD1.avi", 700 * mb), f(listOf(d), "Movie.CD2.avi", 700 * mb)))
        val m = movies(r).single()
        assertEquals("Movie", m.title)
        assertEquals(listOf("Movie.CD1.avi", "Movie.CD2.avi"), m.files.map { it.name })
        assertTrue(shows(r).isEmpty())
    }

    @Test fun cd1AndCd2AtTheRootAreMergedByKey() {
        val r = classify(topFile("Movie.CD1.avi", 700 * mb), topFile("Movie.CD2.avi", 700 * mb))
        val m = movies(r).single()
        assertEquals(listOf("Movie.CD1.avi", "Movie.CD2.avi"), m.files.map { it.name })
    }

    @Test fun cdInSubfolders() {
        val d = "Movie (1999)"
        val r = classify(top(d, f(listOf(d, "CD1"), "film.avi", 700 * mb), f(listOf(d, "CD2"), "film.avi", 700 * mb)))
        val m = movies(r).single()
        assertEquals(2, m.files.size)
        assertEquals("Movie", m.title)
        assertEquals(1999, m.year)
    }

    @Test fun sampleAndExtrasAreIgnored() {
        val d = "Film (2020)"
        val main = f(listOf(d), "Film.2020.1080p.mkv")
        val r = classify(
            top(
                d, main,
                f(listOf(d), "sample.mkv", 50 * mb),
                f(listOf(d, "Extras"), "making.of.mkv", 400 * mb),
                f(listOf(d, "Sample"), "x.mkv", 900 * mb),
            ),
        )
        val m = movies(r).single()
        assertEquals(listOf(main), m.files)
        // a lone "sample" file produces nothing
        assertTrue(classify(topFile("sample.mkv", 50 * mb)).isEmpty())
    }

    // ---- other rules §3.1 -----------------------------------------------------------------------------

    @Test fun smallExtrasAreRemoved() {
        val d = "Film (2020)"
        val main = f(listOf(d), "Film.2020.mkv", 2 * gb)
        val r = classify(
            top(d, main, f(listOf(d), "Film.Trailer.mkv", 2 * gb), f(listOf(d), "dietro.le.quinte.mkv", 200 * mb), f(listOf(d), "Intervista.mkv", 3 * gb)),
        )
        assertEquals(listOf(main), movies(r).single().files)
    }

    @Test fun aSingleSmallFileStaysAMovie() {
        val m = movies(classify(top("Piccolo", f(listOf("Piccolo"), "Piccolo.mkv", 200 * mb)))).single()
        assertEquals("Piccolo", m.title)
    }

    @Test fun blankFileTitleTakesTheFolderWithANumber() {
        val d = "Saga Strana"
        val a = f(listOf(d), "01.mkv")
        val b = f(listOf(d), "02.mkv")
        val ms = movies(classify(top(d, a, b)))
        assertEquals(listOf("Saga Strana (1)", "Saga Strana (2)"), ms.map { it.title })
        assertEquals(2, ms.map { it.key }.distinct().size)
        assertTrue(ms.all { !it.key.startsWith("m:tmdb:") })
    }

    @Test fun folderWithoutLettersAloneUsesTheFile() {
        val m = movies(classify(top("2019", f(listOf("2019"), "Titolo.Vero.2019.mkv")))).single()
        // "2019" has no letters and is not a title with a year, so the title comes from the file
        assertEquals("Titolo Vero", m.title)
        assertEquals(2019, m.year)
    }

    @Test fun fileTitleAsAlternative() {
        val m = movies(classify(top("Il Film", f(listOf("Il Film"), "The.Movie.2019.mkv")))).single()
        assertEquals("Il Film", m.title)
        assertEquals(listOf("The Movie"), m.altTitles)
        assertEquals(2019, m.year)
    }

    @Test fun folderYearTakesPrecedenceOverFileYear() {
        val m = movies(classify(top("Film (2018)", f(listOf("Film (2018)"), "film.2019.mkv")))).single()
        assertEquals(2018, m.year)
    }

    @Test fun containerFolderOfShows() {
        val a = "Alice.in.Borderland.S03.1080p.ENG.ITA"
        val b = "blood of my blood"
        val r = classify(
            top(
                "Serie",
                f(listOf("Serie", a), "Alice.in.Borderland.S03E01.mkv"),
                f(listOf("Serie", a), "Alice.in.Borderland.S03E02.mkv"),
                f(listOf("Serie", b), "Outlander.Blood.of.My.Blood.S01E01.mkv"),
            ),
        )
        val ss = shows(r)
        assertEquals(setOf("Alice in Borderland", "Blood of my blood"), ss.map { it.title }.toSet())
        assertEquals(2, ss.first { it.title == "Alice in Borderland" }.episodes.size)
        assertTrue(movies(r).isEmpty())
    }

    @Test fun containerFolderOfMovies() {
        val r = classify(
            top(
                "Saga",
                f(listOf("Saga", "Film Uno (2001)"), "Film.Uno.2001.mkv"),
                f(listOf("Saga", "Film Due (2003)"), "Film.Due.2003.mkv"),
            ),
        )
        assertEquals(listOf("Film Uno" to 2001, "Film Due" to 2003), movies(r).map { it.title to it.year })
    }

    @Test fun containerOnMultipleLevels() {
        val r = classify(
            top(
                "Archivio",
                f(listOf("Archivio", "Serie", "ShowA"), "ShowA.S01E01.mkv"),
                f(listOf("Archivio", "Serie", "ShowB"), "ShowB.S01E01.mkv"),
                f(listOf("Archivio", "Film", "Uno (2001)"), "Uno.2001.mkv"),
                f(listOf("Archivio", "Film", "Due (2002)"), "Due.2002.mkv"),
            ),
        )
        assertEquals(setOf("ShowA", "ShowB"), shows(r).map { it.title }.toSet())
        assertEquals(setOf("Uno", "Due"), movies(r).map { it.title }.toSet())
    }

    @Test fun folderWithPureSeasonsIsNotAContainer() {
        val r = classify(
            top(
                "Serie X",
                f(listOf("Serie X", "Stagione 1"), "Episodio 1.mkv"),
                f(listOf("Serie X", "Stagione 2"), "Episodio 1.mkv"),
            ),
        )
        val s = shows(r).single()
        assertEquals("Serie X", s.title)
        assertEquals(listOf(1, 2), s.episodes.map { it.season })
    }

    @Test fun folderWithItsOwnVideoIsNotAContainer() {
        val r = classify(
            top(
                "Raccolta",
                f(listOf("Raccolta"), "Primo.2001.mkv"),
                f(listOf("Raccolta", "A"), "Secondo.2002.mkv"),
                f(listOf("Raccolta", "B"), "Terzo.2003.mkv"),
            ),
        )
        assertEquals(3, movies(r).size)
    }

    @Test fun sameShowInTwoFoldersIsMerged() {
        val r = classify(
            top("Show S01", f(listOf("Show S01"), "Show.S01E01.mkv"), f(listOf("Show S01"), "Show.S01E02.mkv")),
            top("Show S02", f(listOf("Show S02"), "Show.S02E01.mkv")),
        )
        val s = shows(r).single()
        assertEquals("Show", s.title)
        assertEquals(listOf(1 to 1, 1 to 2, 2 to 1), s.episodes.map { it.season to it.episode })
    }

    @Test fun twoVersionsOfTheSameMovieAreMerged() {
        val r = classify(
            top("Film (2020)", f(listOf("Film (2020)"), "Film.2020.1080p.mkv")),
            top("Film 2020 4K", f(listOf("Film 2020 4K"), "Film.2020.2160p.mkv")),
        )
        val m = movies(r).single()
        assertEquals(2, m.files.size)
    }

    @Test fun showFolderWithMarkerAndYear() {
        val r = classify(
            top(
                "Doctor Who Classic (1963)",
                f(listOf("Doctor Who Classic (1963)", "Saison 1"), "Doctor Who - S01E015 - Marco Polo (2).mkv"),
            ),
        )
        val s = shows(r).single()
        assertEquals("Doctor Who Classic", s.title)
        assertEquals(1963, s.year)
        assertEquals(15, s.episodes.single().episode)
        assertEquals(listOf("Doctor Who"), s.altTitles)
    }

    @Test fun seasonFolderYearIfTheShowYearIsMissing() {
        val r = classify(
            top("DuckTales", f(listOf("DuckTales", "S02 (1988)"), "Ducktales - S02E01 - Time is Money 1, Marking Time.mp4")),
        )
        val s = shows(r).single()
        assertEquals("DuckTales", s.title)
        assertEquals(1988, s.year)
    }

    @Test fun epEpisodeNumberInsideSeasonFolder() {
        val r = classify(top("Galactica", f(listOf("Galactica", "Season 2"), "galactica.ep3.avi")))
        val e = shows(r).single().episodes.single()
        assertEquals(2, e.season)
        assertEquals(3, e.episode)
    }

    @Test fun showWithoutEpisodeNumberStaysNull() {
        val r = classify(
            top("Show S01", f(listOf("Show S01"), "Show.S01E01.mkv"), f(listOf("Show S01"), "Making of the show.mkv")),
        )
        val e = shows(r).single().episodes
        assertEquals(listOf(1, null), e.map { it.episode })
    }

    @Test fun tmdbIdFromTheFolder() {
        val m = movies(classify(top("Inception (2010) {tmdb-27205}", f(listOf("Inception (2010) {tmdb-27205}"), "film.mkv")))).single()
        assertEquals(27205, m.tmdbId)
        assertEquals("m:tmdb:27205", m.key)
        assertEquals("Inception", m.title)
    }

    @Test fun showWithoutFolderFromRootFiles() {
        val r = classify(topFile("Show.S01E01.1080p.mkv"), topFile("Show.S01E02.1080p.mkv"))
        val s = shows(r).single()
        assertEquals("Show", s.title)
        assertEquals(2, s.episodes.size)
    }

    @Test fun emptyListOrEmptyFolders() {
        assertTrue(classify().isEmpty())
        assertTrue(classify(TopEntry("vuota", "/film/vuota", true, emptyList())).isEmpty())
    }

    @Test fun filesStayTheOriginalOnes() {
        val file = f(listOf("Serie", "ShowA", "Stagione 1"), "ShowA.S01E01.mkv")
        val other = f(listOf("Serie", "ShowB"), "ShowB.S01E01.mkv")
        val s = shows(classify(top("Serie", file, other))).first { it.title == "ShowA" }
        assertSame(file, s.episodes.single().file)
        assertEquals(listOf("Serie", "ShowA", "Stagione 1"), s.episodes.single().file.dirs)
    }
}
