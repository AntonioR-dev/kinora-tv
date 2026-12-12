package it.homecinema.tv.ui.player

import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.SeasonUi
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextEpisodeTest {
    private fun ep(season: Int, number: Int?, tag: String = "") = EpisodeUi(
        ref = MediaRef("k$season-$number$tag", "s", UserMediaType.EPISODE, null, season, number),
        season = season, episode = number, code = "", title = null, overview = null,
        stillUrl = null, file = FileRef("p", 1, 1), fraction = null, watched = false,
    )

    private fun season(number: Int, vararg numbers: Int?) = SeasonUi(number, null, numbers.map { ep(number, it) })

    private fun next(seasons: List<SeasonUi>, s: Int, e: Int) = NextEpisode.after(seasons, s, e)?.ref?.mediaKey

    @Test fun inSameSeason() = assertEquals("k1-2", next(listOf(season(1, 1, 2, 3)), 0, 0))

    @Test fun seasonEndGoesToNextSeason() = assertEquals("k2-1", next(listOf(season(1, 1, 2), season(2, 1, 2)), 0, 1))

    @Test fun missingEpisodeIsSkipped() = assertEquals("k1-6", next(listOf(season(1, 1, 4, 6)), 0, 1))

    @Test fun missingSeasonIsSkipped() = assertEquals("k3-1", next(listOf(season(1, 1), season(3, 1)), 0, 0))

    @Test fun emptySeasonIsSkipped() =
        assertEquals("k3-1", next(listOf(season(1, 1), SeasonUi(2, null, emptyList()), season(3, 1)), 0, 0))

    @Test fun lastRegularEpisodeDoesNotGoToSpecials() = assertNull(next(listOf(season(1, 1, 2), season(0, 1)), 0, 1))

    @Test fun fromSpecialToNextSpecial() = assertEquals("k0-2", next(listOf(season(1, 1), season(0, 1, 2)), 1, 0))

    @Test fun lastSpecialHasNoNext() = assertNull(next(listOf(season(1, 1), season(0, 1, 2)), 1, 1))

    @Test fun unnumberedEpisodesFollowListOrder() = assertEquals("k1-null", next(listOf(SeasonUi(1, null, listOf(ep(1, 1), ep(1, null)))), 0, 0))

    @Test fun episodeNotFound() = assertNull(next(listOf(season(1, 1, 2)), 0, -1))

    @Test fun seasonNotFound() = assertNull(next(listOf(season(1, 1, 2)), 5, 0))
}
