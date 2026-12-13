package it.homecinema.tv.ui.detail

import it.homecinema.tv.R
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.ui.catalog.EN_FORMATS
import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.catalog.SeasonUi
import it.homecinema.tv.ui.catalog.TechInfo
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DetailLogicTest {
    private fun progress(pos: Long, dur: Long) = Progress(
        type = UserMediaType.MOVIE, itemKey = "m", positionMs = pos, durationMs = dur, updatedMs = 0L,
    )

    private fun ep(season: Int, number: Int?, title: String? = null, watched: Boolean = false) = EpisodeUi(
        ref = MediaRef("e:s#$season:$number", "s", UserMediaType.EPISODE, season = season, episode = number),
        season = season, episode = number, code = "S0$season E0$number", title = title, overview = null,
        stillUrl = null, file = FileRef("/a/b.mkv", 1L, 0L), fraction = null, watched = watched,
    )

    @Test fun remainingMinutesRoundUp() {
        assertEquals(42, DetailLogic.remainingMinutes(progress(pos = 52 * 60_000L, dur = 94 * 60_000L)))
        assertEquals(1, DetailLogic.remainingMinutes(progress(pos = 0L, dur = 1_000L)))
        assertEquals(2, DetailLogic.remainingMinutes(progress(pos = 0L, dur = 60_001L)))
        assertEquals("42 min", DetailLogic.remainingText(progress(52 * 60_000L, 94 * 60_000L), EN_FORMATS))
        assertEquals("1 h 2 min", DetailLogic.remainingText(progress(0L, 62 * 60_000L), EN_FORMATS))
    }

    @Test fun remainingMinutesNotComputable() {
        assertNull(DetailLogic.remainingMinutes(null))
        assertNull(DetailLogic.remainingMinutes(progress(5_000L, 0L)))
        assertNull(DetailLogic.remainingMinutes(progress(5_000L, -1L)))
        assertNull(DetailLogic.remainingMinutes(progress(10_000L, 10_000L)))
    }

    @Test fun visibleActions() {
        val none = DetailLogic.movieActions(null, 1)
        assertFalse(none.resume)
        assertFalse(none.showRestart)
        assertFalse(none.showVersions)

        val withProgress = DetailLogic.movieActions(progress(180_000L, 0L), 2)
        assertTrue(withProgress.resume)
        assertTrue(withProgress.showRestart)
        assertTrue(withProgress.showVersions)

        assertFalse(DetailLogic.movieActions(progress(0L, 1_000L), 1).resume)
    }

    @Test fun resumePosition() {
        assertEquals(0L, DetailLogic.resumeMs(null))
        assertEquals(180_000L, DetailLogic.resumeMs(progress(180_000L, 5_000_000L)))
        assertEquals(0L, DetailLogic.resumeMs(progress(-5L, 5_000_000L)))
    }

    @Test fun technicalBadges() {
        val tech = TechInfo("4K", "DV", "DD", "5.1", listOf("IT", "EN"), listOf("IT"))
        assertEquals(listOf("4K DV", "DD 5.1"), DetailLogic.techBadges(tech))
        assertEquals(listOf("1080p"), DetailLogic.techBadges(TechInfo("1080p", null, null, null, emptyList(), emptyList())))
        assertEquals(emptyList<String>(), DetailLogic.techBadges(TechInfo.EMPTY))
        assertEquals("IT, EN", DetailLogic.languages(listOf("IT", "EN", "IT")))
        assertNull(DetailLogic.languages(emptyList()))
    }

    @Test fun movieDataRow() {
        val item = CatalogItem(
            key = "m", type = MediaType.MOVIE, title = "T", sortKey = "t", year = 2025, posterUrl = null,
            posterLargeUrl = null, backdropUrl = null, backdropSmallUrl = null, logoUrl = null,
            genres = listOf("Thriller", "Espionage", "Drama", "Mystery"), runtimeMin = 94, seasonCount = null,
            collection = null, tmdbId = null, addedMs = 0L, unmatched = false,
        )
        assertEquals(listOf("2025", "1 h 34 min", "Thriller", "Espionage", "Drama"), DetailLogic.movieMetaParts(item, EN_FORMATS))
        assertEquals(emptyList<String>(), DetailLogic.movieMetaParts(item.copy(year = null, runtimeMin = 0, genres = emptyList()), EN_FORMATS))
    }

    @Test fun fileAndSizes() {
        assertEquals("Movie.2025.2160p.mkv", DetailLogic.fileName("Movies/Movie.2025.2160p.mkv"))
        assertEquals("b.mkv", DetailLogic.fileName("a\\b.mkv"))
        // Explicit locale: the decimal separator follows it, so the test does not depend on the device locale.
        assertEquals("4.0 GB", DetailLogic.sizeText(4L * 1024 * 1024 * 1024, Locale.US))
        assertEquals("4,0 GB", DetailLogic.sizeText(4L * 1024 * 1024 * 1024, Locale.ITALY))
        assertEquals("700 MB", DetailLogic.sizeText(700L * 1024 * 1024, Locale.US))
        assertNull(DetailLogic.sizeText(0L, Locale.US))
    }

    @Test fun startingEpisode() {
        val s1 = SeasonUi(1, null, listOf(ep(1, 1), ep(1, 2), ep(1, 3)))
        val s0 = SeasonUi(0, null, listOf(ep(0, 1)))
        assertEquals(2, DetailLogic.targetEpisodeIndex(s1, "e:s#1:3"))
        assertEquals(0, DetailLogic.targetEpisodeIndex(s1, "e:s#2:1"))
        assertEquals(0, DetailLogic.targetEpisodeIndex(s1, null))
        assertEquals(s0, DetailLogic.seasonOrFirst(listOf(s1, s0), 0))
        assertEquals(s1, DetailLogic.seasonOrFirst(listOf(s1, s0), 7))
        assertNull(DetailLogic.seasonOrFirst(emptyList(), 1))
        assertEquals(4, DetailLogic.allEpisodeRefs(listOf(s1, s0)).size)
    }

    @Test fun episodeStartFromProgress() {
        assertEquals(0L, DetailLogic.episodeStartMs(ep(1, 1)))
        assertEquals(0L, DetailLogic.episodeStartMs(ep(1, 1).copy(resumeMs = 0L)))
        assertEquals(180_000L, DetailLogic.episodeStartMs(ep(1, 1).copy(resumeMs = 180_000L)))
    }

    @Test fun episodeTexts() {
        assertEquals("S1 E3 · Nebraska", DetailLogic.episodeHeadline(ep(1, 3, "Nebraska"), EN_FORMATS))
        assertEquals("S1 E3", DetailLogic.episodeHeadline(ep(1, 3, " "), EN_FORMATS))
        assertEquals("E5", DetailLogic.episodeFallbackText(ep(1, 5), EN_FORMATS))
        assertEquals("Nebraska · Watched", DetailLogic.episodeSubtitle(ep(1, 3, "Nebraska", watched = true), "Watched"))
        assertEquals("Nebraska", DetailLogic.episodeSubtitle(ep(1, 3, "Nebraska"), "Watched"))
        assertEquals("Watched", DetailLogic.episodeSubtitle(ep(1, 3, null, watched = true), "Watched"))
        assertNull(DetailLogic.episodeSubtitle(ep(1, 3), "Watched"))
    }

    @Test fun showWatchedIcon() {
        assertEquals(R.drawable.ic_check, DetailLogic.showWatchedIcon(false))
        assertEquals(R.drawable.ic_check_circle_fill, DetailLogic.showWatchedIcon(true))
    }
}
