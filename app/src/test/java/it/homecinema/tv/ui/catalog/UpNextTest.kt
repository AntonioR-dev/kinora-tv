package it.homecinema.tv.ui.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpNextTest {
    private fun e(season: Int, watched: Long? = null, progress: Long? = null) = EpisodeState(season, watched, progress)

    @Test fun finishedEpisodeSuggestsTheNext() {
        val eps = listOf(e(1), e(1, watched = 10L), e(1), e(1))
        assertEquals(UpNextPick.Next(2, 10L), UpNext.pick(eps))
    }

    @Test fun seasonRollover() {
        val eps = listOf(e(1, 5L), e(1, 10L), e(2), e(2))
        assertEquals(UpNextPick.Next(2, 10L), UpNext.pick(eps))
    }

    @Test fun missingSeasonIsSkippedBecauseOnlyLocalEpisodesAreListed() {
        // Local episodes: S1E1, S1E2, S3E1 (no S2).
        val eps = listOf(e(1, 5L), e(1, 10L), e(3))
        assertEquals(UpNextPick.Next(2, 10L), UpNext.pick(eps))
    }

    @Test fun gapInNumbersIsSkipped() {
        // Local: E1..E4 watched, E6 present, E5 missing.
        val eps = listOf(e(1, 1L), e(1, 2L), e(1, 3L), e(1, 10L), e(1))
        assertEquals(UpNextPick.Next(4, 10L), UpNext.pick(eps))
    }

    @Test fun alreadyWatchedEpisodesAreSkipped() {
        // Rewatching E1 at 20; E2 was watched earlier, so the suggestion is E3.
        val eps = listOf(e(1, 20L), e(1, 5L), e(1), e(1))
        assertEquals(UpNextPick.Next(2, 20L), UpNext.pick(eps))
    }

    @Test fun watchedFinaleIsNullEvenWithOlderProgress() {
        val eps = listOf(e(1, progress = 5L), e(1, watched = 10L))
        assertNull(UpNext.pick(eps))
    }

    @Test fun progressNewerThanWatchedResumes() {
        val eps = listOf(e(1, watched = 5L), e(1, progress = 10L), e(1))
        assertEquals(UpNextPick.Resume(1, 10L), UpNext.pick(eps))
    }

    @Test fun watchedNewerThanOtherProgressSuggestsNext() {
        val eps = listOf(e(1, progress = 5L), e(1, watched = 10L), e(1))
        assertEquals(UpNextPick.Next(2, 10L), UpNext.pick(eps))
    }

    @Test fun nextEpisodeWithProgressResumesAtWatchedTime() {
        val eps = listOf(e(1, watched = 10L), e(1, progress = 3L), e(1))
        assertEquals(UpNextPick.Resume(1, 10L), UpNext.pick(eps))
    }

    @Test fun watchedSpecialDoesNotSuggest() {
        val eps = listOf(e(1), e(1), e(0, watched = 10L))
        assertNull(UpNext.pick(eps))
    }

    @Test fun watchedSpecialDoesNotChangeTheSuggestion() {
        val eps = listOf(e(1, watched = 5L), e(1), e(0, watched = 10L))
        assertEquals(UpNextPick.Next(1, 5L), UpNext.pick(eps))
    }

    @Test fun specialProgressStillResumes() {
        val eps = listOf(e(1), e(0, progress = 10L))
        assertEquals(UpNextPick.Resume(1, 10L), UpNext.pick(eps))
    }

    @Test fun lastRegularWatchedWithOnlySpecialsLeftIsNull() {
        val eps = listOf(e(1, watched = 5L), e(1, watched = 10L), e(0), e(0))
        assertNull(UpNext.pick(eps))
    }

    @Test fun tieOnTimeTakesTheFurthestAlong() {
        val eps = listOf(e(1, 7L), e(1, 7L), e(1, 7L), e(1), e(1))
        assertEquals(UpNextPick.Next(3, 7L), UpNext.pick(eps))
    }

    @Test fun emptyIsNull() {
        assertNull(UpNext.pick(emptyList()))
    }

    @Test fun nothingWatchedAndNoProgressIsNull() {
        assertNull(UpNext.pick(listOf(e(1), e(1), e(0))))
    }

    @Test fun nextUnwatchedAfterNeverEntersSpecials() {
        val eps = listOf(e(1, 1L), e(0))
        assertNull(UpNext.nextUnwatchedAfter(eps, 0))
        assertEquals(1, UpNext.nextUnwatchedAfter(listOf(e(1, 1L), e(1)), 0))
    }
}
