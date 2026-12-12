package it.homecinema.tv.ui.player

import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.SeasonUi
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun ep(season: Int, number: Int?, key: String = "k$season-$number") = EpisodeUi(
    ref = MediaRef(key, "s", UserMediaType.EPISODE, null, season, number),
    season = season, episode = number, code = "S$season E$number", title = null, overview = null,
    stillUrl = null, file = FileRef("shows/$key.mkv", 1, 1), fraction = null, watched = false,
)

private fun season(number: Int, vararg numbers: Int?) = SeasonUi(number, null, numbers.map { ep(number, it) })

class PlayerEpisodesTest {
    private val seasons = listOf(season(1, 1, 2, 3), season(2, 1, 2), season(0, 1))

    private fun current(season: Int, number: Int?, key: String = "k$season-$number") =
        MediaRef(key, "s", UserMediaType.EPISODE, null, season, number)

    @Test fun foundByKey() {
        val e = PlayerEpisodes.of(seasons, current(2, 1), "bg")!!
        assertEquals(1, e.seasonIndex)
        assertEquals(0, e.episodeIndex)
        assertEquals("k2-2", e.next?.ref?.mediaKey)
        assertEquals("bg", e.fallbackImageUrl)
        assertEquals("k2-1", e.current?.ref?.mediaKey)
    }

    @Test fun foundBySeasonAndEpisode() {
        val e = PlayerEpisodes.of(seasons, current(1, 2, key = "oldKey"), null)!!
        assertEquals(0, e.seasonIndex)
        assertEquals(1, e.episodeIndex)
        assertEquals("k1-3", e.next?.ref?.mediaKey)
    }

    @Test fun notFound() {
        val e = PlayerEpisodes.of(seasons, current(7, 1, key = "other"), null)!!
        assertEquals(0, e.seasonIndex)
        assertEquals(-1, e.episodeIndex)
        assertNull(e.next)
        assertNull(e.current)
    }

    @Test fun withoutNumberNotLookedUpByNumber() {
        val e = PlayerEpisodes.of(seasons, current(1, null, key = "other"), null)!!
        assertEquals(-1, e.episodeIndex)
    }

    @Test fun withoutSeasons() = assertNull(PlayerEpisodes.of(emptyList(), current(1, 1), null))

    @Test fun seasonSizes() {
        assertEquals(listOf(3, 2, 1), PlayerEpisodes.of(seasons, current(1, 1), null)!!.seasonSizes)
    }

    @Test fun logCodeWithoutSpaces() = assertEquals("S1E3", PlayerEpisodes.logCode(ep(1, 3)))
}
