package it.homecinema.tv.ui.explorer

import it.homecinema.tv.library.model.RemoteEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val GB = 1024L * 1024 * 1024

class NextEpisodeFileTest {
    private fun video(name: String, size: Long = GB) = RemoteEntry(name, name, false, size, 0)

    private fun next(current: String, vararg names: String): String? =
        nextEpisodeFile(current, (names.toList() + current).map { video(it) })?.entry?.name

    @Test fun followingEpisode() =
        assertEquals("Show.S01E02.mkv", next("Show.S01E01.mkv", "Show.S01E03.mkv", "Show.S01E02.mkv"))

    @Test fun gapIsSkipped() = assertEquals("Show S01E06.mkv", next("Show S01E04.mkv", "Show S01E06.mkv", "Show S01E02.mkv"))

    @Test fun nextSeasonInTheSameFolder() = assertEquals("Show 2x01.mkv", next("Show 1x10.mkv", "Show 2x01.mkv"))

    @Test fun otherShow() {
        assertNull(next("Show S01E01.mkv", "Other Show S01E02.mkv"))
        assertNull(next("Doctor (1963) S01E01.mkv", "Doctor (2005) S01E02.mkv"))
    }

    @Test fun lastOne() = assertNull(next("Show S01E03.mkv", "Show S01E02.mkv", "Show S01E01.mkv"))

    @Test fun noAlphabeticalGuessing() {
        assertNull(next("Movie (2020).mkv", "Movie 2 (2022).mkv"))
        assertNull(next("Show S01E01.mkv", "Show finale.mkv"))
        assertNull(next("01.mkv", "02.mkv"))
    }

    @Test fun namesWithoutShowTitle() = assertEquals("S01E02.mkv", next("S01E01.mkv", "S01E02.mkv"))

    @Test fun numberingStylesAreNotMixed() = assertNull(next("Show Ep 1.mkv", "Show S01E02.mkv"))

    @Test fun specialsStayApart() {
        assertNull(next("Show S00E01.mkv", "Show S01E01.mkv"))
        assertNull(next("Show S01E09.mkv", "Show S00E12.mkv"))
    }

    @Test fun afterADoubleEpisode() =
        assertEquals("Show S01E03.mkv", next("Show S01E01E02.mkv", "Show S01E02.mkv", "Show S01E03.mkv"))

    @Test fun otherVersionOfTheSameEpisodeIsNotNext() =
        assertNull(next("Show S01E01.mkv", "Show S01E01 1080p.mkv"))

    @Test fun largestVersionWinsAndSamplesAreIgnored() {
        val folder = listOf(
            video("Show S01E02 720p.mkv", GB),
            video("Show S01E02 2160p.mkv", 4 * GB),
            video("Show S01E02 sample.mkv", 1024),
        )
        val found = nextEpisodeFile("Show S01E01.mkv", folder)!!
        assertEquals("Show S01E02 2160p.mkv", found.entry.name)
        assertEquals(1, found.season)
        assertEquals(2, found.episode)
    }

    @Test fun foldersAreNotEpisodes() =
        assertNull(nextEpisodeFile("Show S01E01.mkv", listOf(RemoteEntry("Show S01E02", "Show S01E02", true, 0, 0))))
}
