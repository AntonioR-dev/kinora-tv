package it.homecinema.tv.library.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodePatternsTest {
    private fun ep(name: String) = EpisodePatterns.matchFile(name)

    @Test fun sxxExx() {
        val m = ep("Alice.in.Borderland.S03E01.1080p.REPACK.ENG.ITA")!!
        assertEquals("Alice in Borderland", m.show)
        assertEquals(3, m.season)
        assertEquals(1, m.episode)
        assertNull(m.episodeEnd)
    }

    @Test fun nameStartingWithSxxExxHasEmptyShow() {
        val m = ep("S03E01")!!
        assertEquals("", m.show)
        assertEquals(3, m.season)
        assertEquals(1, m.episode)
    }

    @Test fun twoEpisodesInOneFile() {
        val a = ep("Show.S01E01E02")!!
        assertEquals("Show", a.show)
        assertEquals(1, a.episode)
        assertEquals(2, a.episodeEnd)
        val b = ep("Show.S01E01-E02.1080p")!!
        assertEquals(2, b.episodeEnd)
        val c = ep("Show.S01E05-06.720p")!!
        assertEquals(5, c.episode)
        assertEquals(6, c.episodeEnd)
        // a dash before a resolution is not a range
        val d = ep("Show.S01E05-720p")!!
        assertNull(d.episodeEnd)
    }

    @Test fun uppercaseLongNumbersAndSpokenSeasons() {
        assertEquals(2, ep("show s02e05")!!.season)
        val m = ep("Doctor Who - S01E015 - Marco Polo (2)")!!
        assertEquals("Doctor Who", m.show)
        assertEquals(15, m.episode)
        val it = ep("Serie Stagione 2 Episodio 5")!!
        assertEquals("Serie", it.show)
        assertEquals(2, it.season)
        assertEquals(5, it.episode)
    }

    @Test fun apostropheAndNumberAreNotASeason() {
        assertNull(ep("Ocean's.8.2018.1080p"))
        assertNull(ep("Ocean's 8"))
    }

    @Test fun episodeBeforeTagsBeyondTheStrongMarker() {
        // "FR" is an exact-case tag, but S01E01 is searched in the whole name
        val m = ep("Zorro.(FR).2024.S01E01.TRUEFRENCH.1080p.WEB.EAC3.H265-FW")!!
        assertEquals(1, m.season)
        assertEquals(1, m.episode)
        assertEquals("Zorro (FR) 2024", m.show)
    }

    @Test fun crossFormatNxMM() {
        val m = ep("Show 1x05 Title")!!
        assertEquals("Show", m.show)
        assertEquals(1, m.season)
        assertEquals(5, m.episode)
        assertEquals(13, ep("Show [13x07]")!!.season)
        // codecs and resolutions
        assertNull(ep("Movie 1920x1080 HD"))
        assertNull(ep("Movie x264"))
        assertNull(ep("Movie 2x264"))
        assertNull(ep("Movie 1x720 HD"))
    }

    @Test fun fourDigitSseeWithSafeguardsAgainstYears() {
        val m = ep("Battlestar Galactica - 0208 - Final cut")!!
        assertEquals("Battlestar Galactica", m.show)
        assertEquals(2, m.season)
        assertEquals(8, m.episode)
        // 19xx / 20xx years
        assertNull(ep("Death Race 2000"))
        assertNull(ep("Fantasia 2000 Extra"))
        assertNull(ep("Paris Police 1900 Remastered"))
        assertNull(ep("Blade Runner 2049 Final Cut"))
        // year right after
        assertNull(ep("Chambre 1408 (2007) Extended"))
        assertNull(ep("1408 (2007)"))
        // 4 digits before a tag: the episode is still found
        assertNotNull(ep("Show 0208 720p"))
    }

    @Test fun crime101IsNotAnEpisode() {
        assertNull(ep("crime 101"))
        assertNull(ep("Crime.101.2025.1080p"))
        assertNull(ep("19-LES.101.DALMATIENS"))
        assertNull(ep("foo.103"))
    }

    @Test fun titleWordsAreNotMistaken() {
        for (n in listOf("A.Complete.Unknown.2024.iTA.ENG.AC3.1080p", "black bag", "blood of my blood", "citta di pianura",
            "contact", "It.2017.iTA.ENG.1080p", "It (2017)", "1917.2019.mkv", "2001 A Space Odyssey", "Class of 1999",
            "Blade Runner 2049", "Movie.CD1", "Se7en", "S.W.A.T.", "Super 8")) {
            assertNull(n, ep(n))
        }
    }

    @Test fun epEpisodeWithTextBefore() {
        val m = ep("galactica.ep3")!!
        assertEquals("galactica", m.show)
        assertEquals(3, m.episode)
        assertFalse(m.seasonExplicit)
        assertEquals(4, ep("Show Episodio 4")!!.episode)
        assertEquals(7, ep("Show E07")!!.episode)
    }

    @Test fun seasonFolder() {
        assertEquals(2, EpisodePatterns.matchSeasonFolder("Season 2")!!.season)
        assertEquals(2, EpisodePatterns.matchSeasonFolder("Stagione 2")!!.season)
        assertEquals(2, EpisodePatterns.matchSeasonFolder("Stagione 02")!!.season)
        assertEquals(1, EpisodePatterns.matchSeasonFolder("Saison 1")!!.season)
        val s = EpisodePatterns.matchSeasonFolder("S02")!!
        assertEquals(2, s.season)
        assertNull(s.show)
        val d = EpisodePatterns.matchSeasonFolder("S02 (1988)")!!
        assertEquals(2, d.season)
        val a = EpisodePatterns.matchSeasonFolder("Alice.in.Borderland.S03.1080p.REPACK.ENG.ITA.JAP.H265-TheBlackKing")!!
        assertEquals("Alice in Borderland", a.show)
        assertEquals(3, a.season)
        assertEquals(0, EpisodePatterns.matchSeasonFolder("Specials")!!.season)
    }

    @Test fun nonSeasonFolder() {
        assertNull(EpisodePatterns.matchSeasonFolder("Ocean's 8"))
        assertNull(EpisodePatterns.matchSeasonFolder("Ocean's.8.2018.1080p"))
        assertNull(EpisodePatterns.matchSeasonFolder("crime 101"))
        assertNull(EpisodePatterns.matchSeasonFolder("Super 8"))
        assertNull(EpisodePatterns.matchSeasonFolder("Subs"))
        assertNull(EpisodePatterns.matchSeasonFolder("Show S01E01"))
        assertNull(EpisodePatterns.matchSeasonFolder("Back to the Future"))
    }

    @Test fun episodeOnly() {
        assertEquals(1, EpisodePatterns.matchEpisodeOnly("E01"))
        assertEquals(1, EpisodePatterns.matchEpisodeOnly("Ep 1"))
        assertEquals(3, EpisodePatterns.matchEpisodeOnly("Episodio 3"))
        assertEquals(1, EpisodePatterns.matchEpisodeOnly("01"))
        assertEquals(5, EpisodePatterns.matchEpisodeOnly("05 - Titolo"))
        assertEquals(12, EpisodePatterns.matchEpisodeOnly("12.Titolo.1080p"))
        assertNull(EpisodePatterns.matchEpisodeOnly("Titolo"))
        assertNull(EpisodePatterns.matchEpisodeOnly("1917"))
    }
}
