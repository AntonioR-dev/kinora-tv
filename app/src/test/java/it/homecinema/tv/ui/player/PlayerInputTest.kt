package it.homecinema.tv.ui.player

import it.homecinema.tv.ui.player.PlayerButton.AUDIO
import it.homecinema.tv.ui.player.PlayerButton.SPEED
import it.homecinema.tv.ui.player.PlayerButton.SUBTITLES
import it.homecinema.tv.ui.player.PlayerButton.ZOOM
import it.homecinema.tv.ui.player.PlayerEffect.AdjustSubtitleDelay
import it.homecinema.tv.ui.player.PlayerEffect.CancelScrub
import it.homecinema.tv.ui.player.PlayerEffect.CommitSubtitleDelay
import it.homecinema.tv.ui.player.PlayerEffect.CommitScrub
import it.homecinema.tv.ui.player.PlayerEffect.RestartHideTimer
import it.homecinema.tv.ui.player.PlayerEffect.DismissNextUp
import it.homecinema.tv.ui.player.PlayerEffect.DismissSkip
import it.homecinema.tv.ui.player.PlayerEffect.SkipSegment
import it.homecinema.tv.ui.player.PlayerEffect.PlayEpisode
import it.homecinema.tv.ui.player.PlayerEffect.PlayNext
import it.homecinema.tv.ui.player.PlayerEffect.Scrub
import it.homecinema.tv.ui.player.PlayerEffect.Select
import it.homecinema.tv.ui.player.PlayerEffect.TogglePlay
import it.homecinema.tv.ui.player.PlayerFocus.Bar
import it.homecinema.tv.ui.player.PlayerFocus.Button
import it.homecinema.tv.ui.player.PlayerFocus.Episode
import it.homecinema.tv.ui.player.PlayerFocus.Hidden
import it.homecinema.tv.ui.player.PlayerFocus.Menu
import it.homecinema.tv.ui.player.PlayerFocus.Season
import it.homecinema.tv.ui.player.PlayerFocus.SubtitleDelay
import it.homecinema.tv.ui.player.PlayerFocus.Tab
import it.homecinema.tv.ui.player.PlayerKey.BACK
import it.homecinema.tv.ui.player.PlayerKey.CENTER
import it.homecinema.tv.ui.player.PlayerKey.DOWN
import it.homecinema.tv.ui.player.PlayerKey.FAST_FORWARD
import it.homecinema.tv.ui.player.PlayerKey.LEFT
import it.homecinema.tv.ui.player.PlayerKey.REWIND
import it.homecinema.tv.ui.player.PlayerKey.RIGHT
import it.homecinema.tv.ui.player.PlayerKey.UP
import it.homecinema.tv.ui.player.PlayerTab.EPISODES
import it.homecinema.tv.ui.player.PlayerTab.INFO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerInputTest {
    private val ctx = InputContext(
        scrubbing = false,
        menuSize = mapOf(SPEED to 6, SUBTITLES to 3, AUDIO to 2, ZOOM to 3),
        menuChecked = mapOf(SPEED to 3, SUBTITLES to 0, AUDIO to 1, ZOOM to 0),
        lastButton = SUBTITLES,
        hasError = false,
    )
    private val scrubbing = ctx.copy(scrubbing = true)

    private fun r(focus: PlayerFocus, key: PlayerKey, c: InputContext = ctx) = PlayerInput.reduce(focus, key, c)

    private fun consumed(focus: PlayerFocus, vararg effects: PlayerEffect) =
        Reduction(focus, effects.toList() + RestartHideTimer, consumed = true)

    // Hidden

    @Test fun hiddenCenter() = assertEquals(consumed(Bar, TogglePlay), r(Hidden, CENTER))

    @Test fun hiddenLeftRight() {
        assertEquals(consumed(Bar, Scrub(-1)), r(Hidden, LEFT))
        assertEquals(consumed(Bar, Scrub(1)), r(Hidden, RIGHT))
    }

    @Test fun hiddenUpDown() {
        assertEquals(consumed(Bar), r(Hidden, UP))
        assertEquals(consumed(Bar), r(Hidden, DOWN))
    }

    @Test fun hiddenBackNotConsumed() = assertEquals(Reduction(Hidden, emptyList(), consumed = false), r(Hidden, BACK))

    @Test fun hiddenBackWithPendingSeek() =
        assertEquals(Reduction(Hidden, listOf(CancelScrub), consumed = true), r(Hidden, BACK, scrubbing))

    // Bar

    @Test fun barLeftRight() {
        assertEquals(consumed(Bar, Scrub(-1)), r(Bar, LEFT))
        assertEquals(consumed(Bar, Scrub(1)), r(Bar, RIGHT))
    }

    @Test fun barCenter() {
        assertEquals(consumed(Bar, TogglePlay), r(Bar, CENTER))
        assertEquals(consumed(Bar, CommitScrub), r(Bar, CENTER, scrubbing))
    }

    @Test fun barUpGoesToLastButton() {
        assertEquals(consumed(Button(SUBTITLES)), r(Bar, UP))
        assertEquals(consumed(Button(ZOOM)), r(Bar, UP, ctx.copy(lastButton = ZOOM)))
    }

    @Test fun barDownDoesNothing() = assertEquals(consumed(Bar), r(Bar, DOWN))

    @Test fun barBack() {
        assertEquals(Reduction(Hidden, emptyList(), consumed = true), r(Bar, BACK))
        assertEquals(consumed(Bar, CancelScrub), r(Bar, BACK, scrubbing))
    }

    // Buttons

    @Test fun buttonsLeftRightWithoutWrapping() {
        assertEquals(consumed(Button(SUBTITLES)), r(Button(AUDIO), LEFT))
        assertEquals(consumed(Button(ZOOM)), r(Button(AUDIO), RIGHT))
        assertEquals(consumed(Button(SPEED)), r(Button(SPEED), LEFT))
        assertEquals(consumed(Button(ZOOM)), r(Button(ZOOM), RIGHT))
    }

    @Test fun buttonCenterOpensOnCheckedItem() {
        assertEquals(consumed(Menu(SPEED, 3)), r(Button(SPEED), CENTER))
        assertEquals(consumed(Menu(AUDIO, 1)), r(Button(AUDIO), CENTER))
    }

    @Test fun buttonCenterCheckedAbsentOrOutOfRange() {
        assertEquals(consumed(Menu(AUDIO, 0)), r(Button(AUDIO), CENTER, ctx.copy(menuChecked = mapOf(AUDIO to -1))))
        assertEquals(consumed(Menu(AUDIO, 1)), r(Button(AUDIO), CENTER, ctx.copy(menuChecked = mapOf(AUDIO to 9))))
    }

    @Test fun emptyMenuDoesNotOpen() {
        val noAudio = ctx.copy(menuSize = ctx.menuSize + (AUDIO to 0), menuChecked = ctx.menuChecked + (AUDIO to -1))
        assertEquals(consumed(Button(AUDIO)), r(Button(AUDIO), CENTER, noAudio))
    }

    @Test fun buttonDownUp() {
        assertEquals(consumed(Bar), r(Button(SPEED), DOWN))
        assertEquals(consumed(Button(SPEED)), r(Button(SPEED), UP))
    }

    @Test fun buttonBack() = assertEquals(Reduction(Hidden, emptyList(), consumed = true), r(Button(ZOOM), BACK))

    // Menu

    @Test fun menuUpDownWithLimits() {
        assertEquals(consumed(Menu(SPEED, 2)), r(Menu(SPEED, 3), UP))
        assertEquals(consumed(Menu(SPEED, 4)), r(Menu(SPEED, 3), DOWN))
        assertEquals(consumed(Menu(SPEED, 0)), r(Menu(SPEED, 0), UP))
        assertEquals(consumed(Menu(SPEED, 5)), r(Menu(SPEED, 5), DOWN))
        // The menu got shorter (tracks changed): the index is clamped back in range.
        assertEquals(consumed(Menu(SUBTITLES, 2)), r(Menu(SUBTITLES, 7), DOWN))
    }

    @Test fun menuCenterSelects() {
        assertEquals(consumed(Button(SPEED), Select(SPEED, 1)), r(Menu(SPEED, 1), CENTER))
        assertEquals(consumed(Button(SUBTITLES), Select(SUBTITLES, 2)), r(Menu(SUBTITLES, 5), CENTER))
    }

    @Test fun menuBack() = assertEquals(consumed(Button(AUDIO)), r(Menu(AUDIO, 1), BACK))

    @Test fun menuLeftRightDoNothing() {
        assertEquals(consumed(Menu(ZOOM, 2)), r(Menu(ZOOM, 2), LEFT))
        assertEquals(consumed(Menu(ZOOM, 2)), r(Menu(ZOOM, 2), RIGHT))
    }

    // Media keys

    @Test fun fastForwardRewind() {
        assertEquals(consumed(Bar, Scrub(1)), r(Hidden, FAST_FORWARD))
        assertEquals(consumed(Bar, Scrub(-1)), r(Button(AUDIO), REWIND))
        assertEquals(consumed(Bar, Scrub(1)), r(Menu(SPEED, 2), FAST_FORWARD))
    }

    // Error

    @Test fun withErrorOnlyBackNotConsumed() {
        val error = ctx.copy(hasError = true)
        assertEquals(Reduction(Hidden, emptyList(), consumed = false), r(Hidden, BACK, error))
        assertEquals(Reduction(Hidden, emptyList(), consumed = false), r(Bar, BACK, error))
        for (key in PlayerKey.entries - BACK) {
            val result = r(Bar, key, error)
            assertEquals(Hidden, result.focus)
            assertTrue(result.effects.isEmpty())
            assertTrue(result.consumed)
        }
        assertFalse(r(Menu(SPEED, 1), BACK, error).consumed)
    }

    @Test fun visibleRestartTheTimer() {
        for (focus in listOf(Bar, Button(SPEED), Menu(AUDIO, 0))) {
            for (key in PlayerKey.entries - BACK) {
                assertTrue("$focus $key", RestartHideTimer in r(focus, key).effects)
            }
        }
    }

    // Panel (Info, Episodes): 3 seasons of 5, 4 and 1 episodes; the playing episode is episode 2 of season 1.
    private val panel = ctx.copy(
        tabs = listOf(INFO, EPISODES),
        seasonSizes = listOf(5, 4, 1),
        currentSeason = 1,
        currentEpisode = 2,
    )
    private val oneSeason = panel.copy(seasonSizes = listOf(5), currentSeason = 0)

    @Test fun barDownOpensFirstTab() = assertEquals(consumed(Tab(INFO)), r(Bar, DOWN, panel))

    @Test fun barDownWithoutTabsOrWithSeekStaysOnBar() {
        assertEquals(consumed(Bar), r(Bar, DOWN, panel.copy(tabs = emptyList())))
        assertEquals(consumed(Bar), r(Bar, DOWN, panel.copy(scrubbing = true)))
    }

    @Test fun tabsLeftRightWithoutWrapping() {
        assertEquals(consumed(Tab(EPISODES)), r(Tab(INFO), RIGHT, panel))
        assertEquals(consumed(Tab(EPISODES)), r(Tab(EPISODES), RIGHT, panel))
        assertEquals(consumed(Tab(INFO)), r(Tab(EPISODES), LEFT, panel))
        assertEquals(consumed(Tab(INFO)), r(Tab(INFO), LEFT, panel))
    }

    @Test fun tabUpAndBackReturnToBar() {
        assertEquals(consumed(Bar), r(Tab(INFO), UP, panel))
        assertEquals(consumed(Bar), r(Tab(EPISODES), BACK, panel))
    }

    @Test fun infoTabDownAndCenterDoNothing() {
        assertEquals(consumed(Tab(INFO)), r(Tab(INFO), DOWN, panel))
        assertEquals(consumed(Tab(INFO)), r(Tab(INFO), CENTER, panel))
    }

    @Test fun episodesTabDownGoesToPlayingEpisode() {
        assertEquals(consumed(Episode(1, 2)), r(Tab(EPISODES), DOWN, panel))
        assertEquals(consumed(Episode(1, 2)), r(Tab(EPISODES), CENTER, panel))
    }

    @Test fun episodesTabWithEpisodeNotFoundGoesToFirst() =
        assertEquals(consumed(Episode(0, 0)), r(Tab(EPISODES), DOWN, panel.copy(currentEpisode = -1)))

    @Test fun tabThatNoLongerExistsReturnsToBar() =
        assertEquals(consumed(Bar), r(Tab(EPISODES), LEFT, panel.copy(tabs = listOf(INFO))))

    @Test fun episodesLeftRightWithLimits() {
        assertEquals(consumed(Episode(1, 1)), r(Episode(1, 2), LEFT, panel))
        assertEquals(consumed(Episode(1, 3)), r(Episode(1, 2), RIGHT, panel))
        assertEquals(consumed(Episode(1, 0)), r(Episode(1, 0), LEFT, panel))
        assertEquals(consumed(Episode(1, 3)), r(Episode(1, 3), RIGHT, panel))
    }

    @Test fun episodesDownDoesNothing() = assertEquals(consumed(Episode(1, 2)), r(Episode(1, 2), DOWN, panel))

    @Test fun episodesUpGoesToSeasonsOrToTabWithOnlyOne() {
        assertEquals(consumed(Season(1)), r(Episode(1, 2), UP, panel))
        assertEquals(consumed(Tab(EPISODES)), r(Episode(0, 2), UP, oneSeason))
    }

    @Test fun episodesCenterOnPlayingOneClosesPanel() =
        assertEquals(Reduction(Hidden, emptyList(), consumed = true), r(Episode(1, 2), CENTER, panel))

    @Test fun episodesCenterOnAnotherStartsIt() {
        assertEquals(Reduction(Hidden, listOf(PlayEpisode(1, 3)), consumed = true), r(Episode(1, 3), CENTER, panel))
        // Same position in another season: it is a different episode.
        assertEquals(Reduction(Hidden, listOf(PlayEpisode(0, 2)), consumed = true), r(Episode(0, 2), CENTER, panel))
    }

    @Test fun episodesBackReturnsToBar() = assertEquals(consumed(Bar), r(Episode(1, 2), BACK, panel))

    @Test fun seasonsLeftRightWithLimits() {
        assertEquals(consumed(Season(0)), r(Season(1), LEFT, panel))
        assertEquals(consumed(Season(2)), r(Season(1), RIGHT, panel))
        assertEquals(consumed(Season(0)), r(Season(0), LEFT, panel))
        assertEquals(consumed(Season(2)), r(Season(2), RIGHT, panel))
    }

    @Test fun seasonsDownGoesToPlayingEpisodeOrFirst() {
        assertEquals(consumed(Episode(1, 2)), r(Season(1), DOWN, panel))
        assertEquals(consumed(Episode(0, 0)), r(Season(0), DOWN, panel))
        assertEquals(consumed(Episode(0, 0)), r(Season(0), CENTER, panel))
    }

    @Test fun seasonsUpAndBack() {
        assertEquals(consumed(Tab(EPISODES)), r(Season(1), UP, panel))
        assertEquals(consumed(Bar), r(Season(1), BACK, panel))
    }

    @Test fun fastForwardFromPanelGoesToBarAndSeeks() {
        assertEquals(consumed(Bar, Scrub(1)), r(Episode(1, 2), FAST_FORWARD, panel))
        assertEquals(consumed(Bar, Scrub(-1)), r(Tab(INFO), REWIND, panel))
    }

    @Test fun withErrorThePanelCloses() {
        val result = r(Episode(1, 2), CENTER, panel.copy(hasError = true))
        assertEquals(Reduction(Hidden, emptyList(), consumed = true), result)
    }

    @Test fun panelRestartsTheTimer() {
        for (focus in listOf(Tab(INFO), Tab(EPISODES), Season(1), Episode(1, 3))) {
            for (key in PlayerKey.entries - CENTER) {
                assertTrue("$focus $key", RestartHideTimer in r(focus, key, panel).effects)
            }
        }
    }

    // "Next episode" card

    private val nextUp = ctx.copy(nextUp = true)

    @Test fun nextEpisodeCenterStartsIt() =
        assertEquals(Reduction(Hidden, listOf(PlayNext), consumed = true), r(Hidden, CENTER, nextUp))

    @Test fun nextEpisodeBackDismissesItWithoutClosingVideo() =
        assertEquals(Reduction(Hidden, listOf(DismissNextUp), consumed = true), r(Hidden, BACK, nextUp))

    @Test fun nextEpisodeBackWithPendingSeekCancelsSeek() =
        assertEquals(Reduction(Hidden, listOf(CancelScrub), consumed = true), r(Hidden, BACK, nextUp.copy(scrubbing = true)))

    @Test fun nextEpisodeArrowsShowTheBar() {
        assertEquals(consumed(Bar, Scrub(-1)), r(Hidden, LEFT, nextUp))
        assertEquals(consumed(Bar), r(Hidden, DOWN, nextUp))
    }

    // "Skip intro / Skip recap" pill

    private val skip = ctx.copy(skip = true)

    @Test fun skipCenterSkipsTheSegment() =
        assertEquals(Reduction(Hidden, listOf(SkipSegment), consumed = true), r(Hidden, CENTER, skip))

    @Test fun skipBackDismissesItWithoutClosingVideo() =
        assertEquals(Reduction(Hidden, listOf(DismissSkip), consumed = true), r(Hidden, BACK, skip))

    @Test fun nextEpisodeTakesPrecedenceOverSkip() {
        val both = skip.copy(nextUp = true)
        assertEquals(Reduction(Hidden, listOf(PlayNext), consumed = true), r(Hidden, CENTER, both))
        assertEquals(Reduction(Hidden, listOf(DismissNextUp), consumed = true), r(Hidden, BACK, both))
    }

    @Test fun pendingSeekBackTakesPrecedenceOverSkip() =
        assertEquals(Reduction(Hidden, listOf(CancelScrub), consumed = true), r(Hidden, BACK, skip.copy(scrubbing = true)))

    @Test fun skipArrowsShowTheBar() {
        assertEquals(consumed(Bar, Scrub(-1)), r(Hidden, LEFT, skip))
        assertEquals(consumed(Bar), r(Hidden, DOWN, skip))
    }

    @Test fun skipIgnoredWithControlsVisible() {
        assertEquals(consumed(Bar, TogglePlay), r(Bar, CENTER, skip))
        assertEquals(Reduction(Hidden, emptyList(), consumed = true), r(Bar, BACK, skip))
        assertEquals(Reduction(Hidden, emptyList(), consumed = true), r(Button(ZOOM), BACK, skip))
    }

    @Test fun backWithoutSkipIsNotConsumed() =
        assertEquals(Reduction(Hidden, emptyList(), consumed = false), r(Hidden, BACK))

    // Auto-hiding the controls

    @Test fun onlyBarAndButtonsAutoHide() {
        assertTrue(Bar.autoHides())
        assertTrue(Button(ZOOM).autoHides())
        for (focus in listOf(Hidden, Menu(AUDIO, 0), Tab(INFO), Season(0), Episode(0, 0))) {
            assertFalse("$focus", focus.autoHides())
        }
    }

    @Test fun episodesGoneWithFocusInPanelClosesPanel() {
        val noEpisodes = panel.copy(tabs = listOf(INFO), seasonSizes = emptyList(), currentEpisode = -1)
        assertEquals(consumed(Bar), r(Season(1), RIGHT, noEpisodes))
        assertEquals(consumed(Bar), r(Episode(1, 2), LEFT, noEpisodes))
    }

    @Test fun shrinkingListsClampTheIndices() {
        // panel has seasons of 5, 4 and 1 episodes: Episode(1, 9) and Season(7) no longer exist.
        assertEquals(consumed(Episode(1, 3)), r(Episode(1, 9), DOWN, panel))
        assertEquals(consumed(Season(1)), r(Season(7), LEFT, panel))
    }

    @Test fun inPanel() {
        for (focus in listOf(Tab(INFO), Season(0), Episode(0, 0))) assertTrue("$focus", focus.inPanel)
        for (focus in listOf(Hidden, Bar, Button(SPEED), Menu(SPEED, 0))) assertFalse("$focus", focus.inPanel)
    }

    // Subtitle delay: the subtitles menu has None, 2 tracks and the Delay row (index 3).
    private val withDelayRow = ctx.copy(menuSize = ctx.menuSize + (SUBTITLES to 4), subtitleDelayRow = 3)

    @Test fun menuCenterOnDelayRowOpensAdjustModeWithoutSelect() {
        val result = r(Menu(SUBTITLES, 3), CENTER, withDelayRow)
        assertEquals(consumed(SubtitleDelay), result)
        assertTrue(result.effects.none { it is Select })
    }

    @Test fun menuCenterOnTrackStillSelects() =
        assertEquals(consumed(Button(SUBTITLES), Select(SUBTITLES, 2)), r(Menu(SUBTITLES, 2), CENTER, withDelayRow))

    @Test fun otherMenusIgnoreTheDelayRow() =
        assertEquals(consumed(Button(AUDIO), Select(AUDIO, 1)), r(Menu(AUDIO, 1), CENTER, withDelayRow.copy(subtitleDelayRow = 1)))

    @Test fun menuDownClampsAtDelayRow() = assertEquals(consumed(Menu(SUBTITLES, 3)), r(Menu(SUBTITLES, 3), DOWN, withDelayRow))

    @Test fun menuLeftRightOnDelayRowAreNoOps() {
        assertEquals(consumed(Menu(SUBTITLES, 3)), r(Menu(SUBTITLES, 3), LEFT, withDelayRow))
        assertEquals(consumed(Menu(SUBTITLES, 3)), r(Menu(SUBTITLES, 3), RIGHT, withDelayRow))
    }

    @Test fun delayModeLeftRightAdjust() {
        assertEquals(Reduction(SubtitleDelay, listOf(AdjustSubtitleDelay(-1, 0)), consumed = true), r(SubtitleDelay, LEFT, withDelayRow))
        assertEquals(
            Reduction(SubtitleDelay, listOf(AdjustSubtitleDelay(1, 12)), consumed = true),
            r(SubtitleDelay, RIGHT, withDelayRow.copy(keyRepeat = 12)),
        )
    }

    @Test fun delayModeOkAndBackCommitAndReturnToTheMenuRow() {
        val expected = consumed(Menu(SUBTITLES, 3), CommitSubtitleDelay)
        assertEquals(expected, r(SubtitleDelay, CENTER, withDelayRow))
        assertEquals(expected, r(SubtitleDelay, BACK, withDelayRow))
    }

    @Test fun delayModeUpDownConsumed() {
        assertEquals(Reduction(SubtitleDelay, emptyList(), consumed = true), r(SubtitleDelay, UP, withDelayRow))
        assertEquals(Reduction(SubtitleDelay, emptyList(), consumed = true), r(SubtitleDelay, DOWN, withDelayRow))
    }

    @Test fun delayModeFastForwardCommitsThenScrubs() {
        assertEquals(consumed(Bar, CommitSubtitleDelay, Scrub(1)), r(SubtitleDelay, FAST_FORWARD, withDelayRow))
        assertEquals(consumed(Bar, CommitSubtitleDelay, Scrub(-1)), r(SubtitleDelay, REWIND, withDelayRow))
    }

    @Test fun delayModeNeverAutoHides() {
        assertFalse(SubtitleDelay.autoHides())
        assertTrue(SubtitleDelay.delayAdjusting)
    }
}
