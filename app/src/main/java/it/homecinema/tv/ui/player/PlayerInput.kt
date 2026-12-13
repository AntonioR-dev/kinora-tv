package it.homecinema.tv.ui.player

/** Round buttons of the controls, from left to right. */
enum class PlayerButton { SPEED, SUBTITLES, AUDIO, ZOOM }

/**
 * "Virtual" focus of the controls: a single Compose element holds the real focus and this state
 * decides what to highlight. [Hidden]: controls hidden; [Bar]: progress bar. Panel below the
 * bar: [Tab] a tab (Info, Episodes), [Season] the season row, [Episode] an episode; the
 * indices are positions in [PlayerEpisodes.seasons].
 */
sealed interface PlayerFocus {
    data object Hidden : PlayerFocus
    data object Bar : PlayerFocus
    data class Button(val b: PlayerButton) : PlayerFocus
    data class Menu(val b: PlayerButton, val index: Int) : PlayerFocus

    /** Subtitle delay adjust mode (opened from the "Delay" row of the subtitles menu): only the pill and the subtitles show. */
    data object SubtitleDelay : PlayerFocus
    data class Tab(val tab: PlayerTab) : PlayerFocus
    data class Season(val season: Int) : PlayerFocus
    data class Episode(val season: Int, val episode: Int) : PlayerFocus
}

/** The tab panel is open: the controls move up and do not hide on their own. */
val PlayerFocus.inPanel: Boolean get() = this is PlayerFocus.Tab || this is PlayerFocus.Season || this is PlayerFocus.Episode

/** The subtitle delay pill is open. */
val PlayerFocus.delayAdjusting: Boolean get() = this == PlayerFocus.SubtitleDelay

/** With this focus the controls hide after 5 s of inactivity (bar or buttons, not menu or panel). */
internal fun PlayerFocus.autoHides(): Boolean = this == PlayerFocus.Bar || this is PlayerFocus.Button

enum class PlayerKey { CENTER, LEFT, RIGHT, UP, DOWN, BACK, FAST_FORWARD, REWIND }

/** Actions the reducer asks its caller to perform. */
sealed interface PlayerEffect {
    data object TogglePlay : PlayerEffect
    data class Scrub(val dir: Int) : PlayerEffect
    data object CommitScrub : PlayerEffect
    data object CancelScrub : PlayerEffect
    data class Select(val b: PlayerButton, val index: Int) : PlayerEffect
    data object RestartHideTimer : PlayerEffect

    /** OK on a panel episode ([season] and [episode] are positions in the list). */
    data class PlayEpisode(val season: Int, val episode: Int) : PlayerEffect

    /** OK on the "Next episode" card. */
    data object PlayNext : PlayerEffect

    /** Back on the "Next episode" card: no automatic switch. */
    data object DismissNextUp : PlayerEffect

    /** OK on the "Skip intro / Skip recap" pill: seek to the end of the range. */
    data object SkipSegment : PlayerEffect

    /** Back on the skip pill: hidden for that range only. */
    data object DismissSkip : PlayerEffect

    /** Left/Right in the delay adjust mode: [dir] -1/+1, [repeat] key repeat count (0 = fresh press). */
    data class AdjustSubtitleDelay(val dir: Int, val repeat: Int) : PlayerEffect

    /** Leaving the delay adjust mode: the value is saved. */
    data object CommitSubtitleDelay : PlayerEffect
}

/**
 * External state the reducer needs. [scrubbing]: a seek is pending. [menuSize] and
 * [menuChecked]: items and checked item of each menu (-1 = none). [lastButton]: last button
 * used, where Up from the bar returns to. [hasError]: playback error, controls off.
 * Panel: [tabs] available tabs (empty = no panel), [seasonSizes] episodes of each season,
 * [currentSeason]/[currentEpisode] episode being played (-1 = not found); [nextUp]: the
 * "Next episode" card is visible; [skip]: the skip pill is visible (the card wins over it).
 * [subtitleDelayRow]: index of the "Delay" row in the subtitles menu (-1 = none). [keyRepeat]: repeat count of the key (0 = fresh press).
 */
data class InputContext(
    val scrubbing: Boolean,
    val menuSize: Map<PlayerButton, Int>,
    val menuChecked: Map<PlayerButton, Int>,
    val lastButton: PlayerButton,
    val hasError: Boolean,
    val tabs: List<PlayerTab> = emptyList(),
    val seasonSizes: List<Int> = emptyList(),
    val currentSeason: Int = 0,
    val currentEpisode: Int = -1,
    val nextUp: Boolean = false,
    val skip: Boolean = false,
    val subtitleDelayRow: Int = -1,
    val keyRepeat: Int = 0,
)

/** [consumed] false: the key goes on (Back with the controls hidden closes the video). */
data class Reduction(val focus: PlayerFocus, val effects: List<PlayerEffect>, val consumed: Boolean)

/** Player control keys: pure function from the focus and the key to the new focus and the actions. */
object PlayerInput {
    fun reduce(focus: PlayerFocus, key: PlayerKey, ctx: InputContext): Reduction {
        // With an error only Back matters, and it is not consumed: it closes the video.
        if (ctx.hasError) return Reduction(PlayerFocus.Hidden, emptyList(), consumed = key != PlayerKey.BACK)
        // Fast forward/rewind: always on the bar (an open menu closes).
        if (key == PlayerKey.FAST_FORWARD || key == PlayerKey.REWIND) {
            val dir = if (key == PlayerKey.FAST_FORWARD) 1 else -1
            // Leaving the delay adjust mode saves the value first.
            return if (focus == PlayerFocus.SubtitleDelay) {
                shown(PlayerFocus.Bar, PlayerEffect.CommitSubtitleDelay, PlayerEffect.Scrub(dir))
            } else {
                shown(PlayerFocus.Bar, PlayerEffect.Scrub(dir))
            }
        }
        return when (focus) {
            PlayerFocus.Hidden -> hidden(key, ctx)
            PlayerFocus.Bar -> bar(key, ctx)
            is PlayerFocus.Button -> button(focus, key, ctx)
            is PlayerFocus.Menu -> menu(focus, key, ctx)
            PlayerFocus.SubtitleDelay -> subtitleDelay(key, ctx)
            is PlayerFocus.Tab -> tab(focus, key, ctx)
            is PlayerFocus.Season -> season(focus, key, ctx)
            is PlayerFocus.Episode -> episode(focus, key, ctx)
        }
    }

    private fun hidden(key: PlayerKey, ctx: InputContext): Reduction = when (key) {
        // With the "Next episode" card visible, OK moves straight to the next episode (otherwise it would resume this one).
        PlayerKey.CENTER -> if (ctx.nextUp) {
            Reduction(PlayerFocus.Hidden, listOf(PlayerEffect.PlayNext), consumed = true)
        } else if (ctx.skip) {
            Reduction(PlayerFocus.Hidden, listOf(PlayerEffect.SkipSegment), consumed = true)
        } else {
            shown(PlayerFocus.Bar, PlayerEffect.TogglePlay)
        }
        PlayerKey.LEFT -> shown(PlayerFocus.Bar, PlayerEffect.Scrub(-1))
        PlayerKey.RIGHT -> shown(PlayerFocus.Bar, PlayerEffect.Scrub(1))
        PlayerKey.UP, PlayerKey.DOWN -> shown(PlayerFocus.Bar)
        // A pending seek shows the bar even with the focus hidden: Back cancels it (it takes precedence
        // over the next-episode card, which is not shown while a seek is pending).
        PlayerKey.BACK -> when {
            ctx.scrubbing -> Reduction(PlayerFocus.Hidden, listOf(PlayerEffect.CancelScrub), consumed = true)
            ctx.nextUp -> Reduction(PlayerFocus.Hidden, listOf(PlayerEffect.DismissNextUp), consumed = true)
            ctx.skip -> Reduction(PlayerFocus.Hidden, listOf(PlayerEffect.DismissSkip), consumed = true)
            else -> Reduction(PlayerFocus.Hidden, emptyList(), consumed = false)
        }
        PlayerKey.FAST_FORWARD, PlayerKey.REWIND -> error("handled above")
    }

    private fun bar(key: PlayerKey, ctx: InputContext): Reduction = when (key) {
        PlayerKey.LEFT -> shown(PlayerFocus.Bar, PlayerEffect.Scrub(-1))
        PlayerKey.RIGHT -> shown(PlayerFocus.Bar, PlayerEffect.Scrub(1))
        PlayerKey.CENTER -> shown(PlayerFocus.Bar, if (ctx.scrubbing) PlayerEffect.CommitScrub else PlayerEffect.TogglePlay)
        PlayerKey.UP -> shown(PlayerFocus.Button(ctx.lastButton))
        // Down opens the panel (first tab); with a pending seek it stays on the bar, where OK confirms it.
        PlayerKey.DOWN -> shown(ctx.tabs.firstOrNull()?.takeIf { !ctx.scrubbing }?.let { PlayerFocus.Tab(it) } ?: PlayerFocus.Bar)
        PlayerKey.BACK -> if (ctx.scrubbing) {
            shown(PlayerFocus.Bar, PlayerEffect.CancelScrub)
        } else {
            Reduction(PlayerFocus.Hidden, emptyList(), consumed = true)
        }
        PlayerKey.FAST_FORWARD, PlayerKey.REWIND -> error("handled above")
    }

    private fun button(focus: PlayerFocus.Button, key: PlayerKey, ctx: InputContext): Reduction {
        val buttons = PlayerButton.entries
        val at = focus.b.ordinal
        return when (key) {
            PlayerKey.LEFT -> shown(PlayerFocus.Button(buttons[(at - 1).coerceAtLeast(0)]))
            PlayerKey.RIGHT -> shown(PlayerFocus.Button(buttons[(at + 1).coerceAtMost(buttons.size - 1)]))
            PlayerKey.CENTER -> {
                val size = ctx.menuSize[focus.b] ?: 0
                // An empty menu (e.g. no supported audio) does not open.
                if (size <= 0) {
                    shown(focus)
                } else {
                    val checked = (ctx.menuChecked[focus.b] ?: 0).coerceIn(0, size - 1)
                    shown(PlayerFocus.Menu(focus.b, checked))
                }
            }
            PlayerKey.DOWN -> shown(PlayerFocus.Bar)
            PlayerKey.UP -> shown(focus)
            PlayerKey.BACK -> Reduction(PlayerFocus.Hidden, emptyList(), consumed = true)
            PlayerKey.FAST_FORWARD, PlayerKey.REWIND -> error("handled above")
        }
    }

    private fun menu(focus: PlayerFocus.Menu, key: PlayerKey, ctx: InputContext): Reduction {
        val last = ((ctx.menuSize[focus.b] ?: 0) - 1).coerceAtLeast(0)
        return when (key) {
            PlayerKey.UP -> shown(focus.copy(index = (focus.index - 1).coerceIn(0, last)))
            PlayerKey.DOWN -> shown(focus.copy(index = (focus.index + 1).coerceIn(0, last)))
            PlayerKey.CENTER -> if (focus.b == PlayerButton.SUBTITLES && ctx.subtitleDelayRow >= 0 && focus.index.coerceIn(0, last) == ctx.subtitleDelayRow) {
                // The "Delay" row opens the adjust mode: nothing is selected.
                shown(PlayerFocus.SubtitleDelay)
            } else {
                shown(PlayerFocus.Button(focus.b), PlayerEffect.Select(focus.b, focus.index.coerceIn(0, last)))
            }
            PlayerKey.BACK -> shown(PlayerFocus.Button(focus.b))
            PlayerKey.LEFT, PlayerKey.RIGHT -> shown(focus)
            PlayerKey.FAST_FORWARD, PlayerKey.REWIND -> error("handled above")
        }
    }

    /** Delay adjust mode: Left/Right change the value; OK or Back save it and return to the Delay row; Up/Down do nothing. */
    private fun subtitleDelay(key: PlayerKey, ctx: InputContext): Reduction = when (key) {
        PlayerKey.LEFT -> Reduction(PlayerFocus.SubtitleDelay, listOf(PlayerEffect.AdjustSubtitleDelay(-1, ctx.keyRepeat)), consumed = true)
        PlayerKey.RIGHT -> Reduction(PlayerFocus.SubtitleDelay, listOf(PlayerEffect.AdjustSubtitleDelay(1, ctx.keyRepeat)), consumed = true)
        PlayerKey.UP, PlayerKey.DOWN -> Reduction(PlayerFocus.SubtitleDelay, emptyList(), consumed = true)
        PlayerKey.CENTER, PlayerKey.BACK ->
            shown(PlayerFocus.Menu(PlayerButton.SUBTITLES, ctx.subtitleDelayRow.coerceAtLeast(0)), PlayerEffect.CommitSubtitleDelay)
        PlayerKey.FAST_FORWARD, PlayerKey.REWIND -> error("handled above")
    }

    private fun tab(focus: PlayerFocus.Tab, key: PlayerKey, ctx: InputContext): Reduction {
        val at = ctx.tabs.indexOf(focus.tab)
        // A tab that no longer exists (e.g. the episodes vanished after a new scan): go back to the bar.
        if (at < 0) return shown(PlayerFocus.Bar)
        return when (key) {
            PlayerKey.LEFT -> shown(PlayerFocus.Tab(ctx.tabs[(at - 1).coerceAtLeast(0)]))
            PlayerKey.RIGHT -> shown(PlayerFocus.Tab(ctx.tabs[(at + 1).coerceAtMost(ctx.tabs.size - 1)]))
            PlayerKey.UP, PlayerKey.BACK -> shown(PlayerFocus.Bar)
            // Info has nothing to go down into.
            PlayerKey.DOWN, PlayerKey.CENTER ->
                if (focus.tab == PlayerTab.EPISODES && ctx.seasonSizes.isNotEmpty()) {
                    shown(currentEpisodeFocus(ctx))
                } else {
                    shown(focus)
                }
            PlayerKey.FAST_FORWARD, PlayerKey.REWIND -> error("handled above")
        }
    }

    private fun season(focus: PlayerFocus.Season, key: PlayerKey, ctx: InputContext): Reduction {
        // After a new scan the episodes may vanish: the empty panel closes.
        if (PlayerTab.EPISODES !in ctx.tabs) return shown(PlayerFocus.Bar)
        val s = focus.season.coerceIn(0, (ctx.seasonSizes.size - 1).coerceAtLeast(0))
        return when (key) {
            PlayerKey.LEFT -> shown(PlayerFocus.Season((s - 1).coerceAtLeast(0)))
            PlayerKey.RIGHT -> shown(PlayerFocus.Season((s + 1).coerceAtMost((ctx.seasonSizes.size - 1).coerceAtLeast(0))))
            PlayerKey.UP -> shown(PlayerFocus.Tab(PlayerTab.EPISODES))
            PlayerKey.BACK -> shown(PlayerFocus.Bar)
            PlayerKey.DOWN, PlayerKey.CENTER ->
                shown(PlayerFocus.Episode(s, if (s == ctx.currentSeason && ctx.currentEpisode >= 0) ctx.currentEpisode else 0))
            PlayerKey.FAST_FORWARD, PlayerKey.REWIND -> error("handled above")
        }
    }

    private fun episode(focus: PlayerFocus.Episode, key: PlayerKey, ctx: InputContext): Reduction {
        if (PlayerTab.EPISODES !in ctx.tabs) return shown(PlayerFocus.Bar)
        val s = focus.season.coerceIn(0, (ctx.seasonSizes.size - 1).coerceAtLeast(0))
        val last = ((ctx.seasonSizes.getOrNull(s) ?: 0) - 1).coerceAtLeast(0)
        val e = focus.episode.coerceIn(0, last)
        return when (key) {
            PlayerKey.LEFT -> shown(PlayerFocus.Episode(s, (e - 1).coerceAtLeast(0)))
            PlayerKey.RIGHT -> shown(PlayerFocus.Episode(s, (e + 1).coerceAtMost(last)))
            PlayerKey.UP ->
                shown(if (ctx.seasonSizes.size > 1) PlayerFocus.Season(s) else PlayerFocus.Tab(PlayerTab.EPISODES))
            PlayerKey.DOWN -> shown(PlayerFocus.Episode(s, e))
            PlayerKey.BACK -> shown(PlayerFocus.Bar)
            // The episode being played only closes the panel; any other one starts.
            PlayerKey.CENTER -> Reduction(
                PlayerFocus.Hidden,
                if (s == ctx.currentSeason && e == ctx.currentEpisode) emptyList() else listOf(PlayerEffect.PlayEpisode(s, e)),
                consumed = true,
            )
            PlayerKey.FAST_FORWARD, PlayerKey.REWIND -> error("handled above")
        }
    }

    /** Focus on the episode being played; if it cannot be found, on the first one of the first season. */
    private fun currentEpisodeFocus(ctx: InputContext): PlayerFocus =
        if (ctx.currentEpisode >= 0) {
            PlayerFocus.Episode(ctx.currentSeason, ctx.currentEpisode)
        } else {
            PlayerFocus.Episode(0, 0)
        }

    /** Key consumed with the controls visible: besides the actions, the hide timer restarts. */
    private fun shown(focus: PlayerFocus, vararg effects: PlayerEffect): Reduction =
        Reduction(focus, effects.toList() + PlayerEffect.RestartHideTimer, consumed = true)
}
