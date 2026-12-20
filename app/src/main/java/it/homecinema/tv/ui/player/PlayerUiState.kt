@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import it.homecinema.tv.segments.EndCredits
import it.homecinema.tv.segments.SkipRange
import it.homecinema.tv.ui.settings.PlaybackSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAG = "FilmPerf"

/** The controls hide after the last key press (only during playback). */
private const val AUTO_HIDE_MS = 5_000L

/** Duration of the "speed unavailable" notice. */
private const val SPEED_NOTICE_MS = 4_000L

/**
 * State of the player controls, with "virtual" focus (docs/UI_DESIGN.md §B8): a single Compose
 * element has the real focus, keys go from [onKey] to the pure reducer [PlayerInput] and from there it
 * is decided what to highlight. It also holds the accumulated seek, the timer that hides the controls and
 * the menu choices. Create it with [rememberPlayerUiState].
 */
@Stable
class PlayerUiState(
    private val player: Player,
    private val scope: CoroutineScope,
    private val settings: PlaybackSettings = PlaybackSettings(),
) {
    /** The next episode starts by itself (the card then shows a countdown). */
    internal val autoplayNext: Boolean get() = settings.autoplay

    /** What has the virtual focus ([PlayerFocus.Hidden] = controls hidden). */
    var focus: PlayerFocus by mutableStateOf(PlayerFocus.Hidden)
        private set

    /** Target point of the pending seek; null if there is none. */
    var scrubTargetMs: Long? by mutableStateOf(null)
        private set

    /** Format chosen in the menu; the integrator applies it to PlayerView.resizeMode (PlayerOverlay calls onZoom). */
    var zoom: ZoomMode by mutableStateOf(ZoomMode.FIT)
        private set

    /** Playback error: controls off, only Back counts. Set by PlayerOverlay. */
    internal var hasError by mutableStateOf(false)
        private set

    /** Controls visible: focus on the bar, buttons, menu or panel, or a pending seek. */
    val visible: Boolean get() = !hasError && (focus != PlayerFocus.Hidden || scrubTargetMs != null)

    /** The tab panel is open (Info, Episodes). */
    val panelOpen: Boolean get() = focus.inPanel

    /** Available panel tabs (empty = Down from the bar does nothing) and the series episodes; set by PlayerScreen. */
    internal var tabs: List<PlayerTab> by mutableStateOf(emptyList())
    internal var episodes: PlayerEpisodes? by mutableStateOf(null)

    /** Called after a pick in the audio or subtitles menu, with the track type. */
    internal var onTrackPicked: (Int) -> Unit = {}

    /** Called by OK on a panel episode (positions in the list) and from the next-episode card. */
    internal var onPlayEpisode: (season: Int, episode: Int) -> Unit = { _, _ -> }
    internal var onPlayNext: () -> Unit = {}

    private val nextUp = NextUpState(settings.leadMs, settings.autoplay)

    /** End credits of the episode, filled in by PlayerScreen once they are known. */
    internal var credits: EndCredits?
        get() = nextUp.credits
        set(value) {
            nextUp.credits = value
        }

    /** The countdown of the card ran out during the credits: the next episode is due. */
    internal var onAutoNext: () -> Unit = {}

    /** Seconds shown on the card, null = none. */
    internal val nextUpSeconds: Int? get() = nextUp.seconds

    /** The card is due and there is a next episode (see [NextUpRules.armedAt]); updated by [updateNextUp]. */
    internal val nextUpArmed: Boolean get() = nextUp.armed

    /** The user dismissed the card with Back: no automatic switch until the position goes back before the card. */
    val nextUpDismissed: Boolean get() = nextUp.dismissed

    /** Nothing in the way of the card and of the skip pill. */
    private val unobstructed: Boolean get() = focus == PlayerFocus.Hidden && scrubTargetMs == null && !hasError

    /** "Next episode" card visible: only with the controls hidden and no pending seek. */
    val nextUpShown: Boolean
        get() = nextUpArmed && !nextUpDismissed && unobstructed

    /** Skippable ranges of the episode (intro, recap), filled in by PlayerScreen once they are known. */
    internal var skipRanges: List<SkipRange> by mutableStateOf(emptyList())

    /** Range whose pill is due (see [SkipTracker]); updated by [updateSkip]. */
    internal var skipActive: SkipRange? by mutableStateOf(null)

    private val skipTracker = SkipTracker()

    /** Skip pill visible: same conditions as the "Next episode" card, which takes precedence. */
    val skipShown: Boolean
        get() = skipActive != null && !nextUpArmed && unobstructed

    // Player state read by the UI: updated from the listener (see rememberPlayerUiState).
    internal var tracks: Tracks by mutableStateOf(player.currentTracks)
        private set
    internal var params: TrackSelectionParameters by mutableStateOf(player.trackSelectionParameters)
        private set
    internal var speed: Float by mutableFloatStateOf(player.playbackParameters.speed)
        private set
    internal var playWhenReady: Boolean by mutableStateOf(player.playWhenReady)
        private set
    private var playbackState: Int by mutableStateOf(player.playbackState)

    /** Waiting for data while playback is wanted (the spinner appears after 400 ms, see PlayerOverlay). */
    internal val buffering: Boolean get() = playbackState == Player.STATE_BUFFERING && playWhenReady

    /** "Speed not available with this audio" notice visible. */
    internal var speedUnavailable: Boolean by mutableStateOf(false)
        private set

    // Items of the audio and subtitle menus: recomputed only when the tracks change (see updateTracks),
    // not on every key.
    internal var audio: List<TrackOption> by mutableStateOf(audioOptions(tracks))
        private set
    internal var text: List<TrackOption> by mutableStateOf(textOptions(tracks))
        private set

    /** Subtitle delay in ms (positive = subtitles appear later); 0 = in sync with the file. */
    var subtitleDelayMs: Int by mutableIntStateOf(0)
        private set

    /** The delay adjust pill is open: controls and menu are off, only the pill and the subtitles show. */
    val delayAdjusting: Boolean get() = focus.delayAdjusting

    /** Last key pressed in the adjust mode (-1 = minus, +1 = plus) and a counter that changes at every press: the pill flashes the circle. */
    internal var delayPressDir: Int by mutableIntStateOf(0)
        private set
    internal var delayPressTick: Int by mutableIntStateOf(0)
        private set

    /** Every step of the delay (live, no saving): the integrator hands it to the text renderer. */
    internal var onSubtitleDelay: (Int) -> Unit = {}

    /** The adjust mode is left: the integrator saves the value. */
    internal var onSubtitleDelayCommit: (Int) -> Unit = {}

    /** Sets the delay without calling the callbacks (restore of the saved value; the integrator applies it itself). */
    internal fun restoreSubtitleDelay(ms: Int) {
        subtitleDelayMs = ms.coerceIn(SubtitleDelayRules.MIN_MS, SubtitleDelayRules.MAX_MS)
    }

    /** Called when the seek is confirmed, with the target point (in ms). */
    internal var onSeekCommit: (Long) -> Unit = { player.seekTo(it) }

    private val scrubber = SeekScrubber(
        scope,
        onCommit = ::scrubCommitted,
        seek = SeekAccumulator(settings.seekStep.backMs, settings.seekStep.forwardMs),
    )
    private var lastButton = PlayerButton.SUBTITLES
    private var hideJob: Job? = null
    private var speedJob: Job? = null

    // Speed chosen from the menu, to notice if the player rejects it.
    private var requestedSpeed: Float? = null

    /** Keys whose KeyDown was consumed here: their KeyUp is consumed too, the others' is not. */
    private val pressed = HashSet<PlayerKey>()

    /**
     * Remote-control keys (arrows, center, Back). It acts on KeyDown; KeyUp is consumed only if
     * its KeyDown was ours, so Back with the controls hidden reaches FilmApp's BackHandler intact.
     */
    fun onKey(e: KeyEvent): Boolean {
        val key = playerKey(e.key) ?: return false
        return when (e.type) {
            KeyEventType.KeyDown -> {
                val repeat = e.nativeKeyEvent.repeatCount
                // Center and Back held down count only once.
                if (repeat > 0 && (key == PlayerKey.CENTER || key == PlayerKey.BACK)) return key in pressed
                val consumed = handle(key, repeat)
                if (consumed) pressed += key else pressed -= key
                consumed
            }
            KeyEventType.KeyUp -> pressed.remove(key)
            else -> false
        }
    }

    /**
     * Remote-control fast forward/rewind (KeyDown, from PlayerKeyRouter): moves the target point and
     * shows the bar. The other media keys (play/pause) are left to the integrator.
     */
    fun onMediaKey(keyCode: Int, repeatCount: Int) {
        val key = when (keyCode) {
            android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> PlayerKey.FAST_FORWARD
            android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> PlayerKey.REWIND
            else -> return
        }
        handle(key, repeatCount)
    }

    /** Shows the controls (focus on the bar if they were hidden), e.g. after a pause from the remote. */
    fun show() {
        if (hasError) return
        if (focus == PlayerFocus.Hidden) focus = PlayerFocus.Bar
        restartHideTimer()
    }

    /** Removes bar and buttons, which would hide the "Next episode" card. */
    internal fun yieldToNextUp() {
        if (focus == PlayerFocus.Bar || focus is PlayerFocus.Button) {
            focus = PlayerFocus.Hidden
            hideJob?.cancel()
        }
    }

    internal fun menuSize(b: PlayerButton): Int = when (b) {
        PlayerButton.SPEED -> SpeedMenu.SPEEDS.size
        // None, the tracks and the "Delay" row.
        PlayerButton.SUBTITLES -> text.size + 2
        PlayerButton.AUDIO -> audio.size
        PlayerButton.ZOOM -> ZoomMode.entries.size
    }

    internal fun menuChecked(b: PlayerButton): Int = when (b) {
        PlayerButton.SPEED -> SpeedMenu.indexOf(speed)
        PlayerButton.SUBTITLES -> textCheckedIndex(text, params)
        PlayerButton.AUDIO -> audioCheckedIndex(audio)
        PlayerButton.ZOOM -> zoom.ordinal
    }

    /**
     * Position and duration from PlayerScreen's ticker (only if there is a next episode), [deltaRealtimeMs] after
     * the previous call. During the credits the countdown moves only while the card is on screen and the video
     * [isPlaying]; when it runs out [onAutoNext] is called. Otherwise the switch happens at the end of the file.
     */
    internal fun updateNextUp(positionMs: Long, durationMs: Long, deltaRealtimeMs: Long = 0L, isPlaying: Boolean = false) {
        val wasArmed = nextUpArmed
        val expired = nextUp.update(positionMs, durationMs, deltaRealtimeMs, isPlaying, unobstructed)
        if (nextUpArmed && !wasArmed) {
            Log.i(TAG, "nextup armed left=${NextUpRules.secondsLeft(positionMs, durationMs)}s next=${episodes?.next?.let { PlayerEpisodes.logCode(it) }}")
        }
        if (expired) onAutoNext()
    }

    /** Position from PlayerScreen's skip ticker. */
    internal fun updateSkip(positionMs: Long) {
        val active = skipTracker.update(positionMs, skipRanges)
        if (active == skipActive) return
        skipActive = active
        if (active != null) Log.i(TAG, "skip shown ${active.kind.name.lowercase()}")
    }

    internal fun updateError(error: Boolean) {
        if (hasError == error) return
        hasError = error
        if (error) {
            if (focus.delayAdjusting) onSubtitleDelayCommit(subtitleDelayMs)
            focus = PlayerFocus.Hidden
            cancelScrub()
            hideJob?.cancel()
        }
    }

    internal val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            updateTracks(tracks)
        }

        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
            params = parameters
        }

        // With AC3/E-AC3 direct output the player goes back to 1× by itself, and only once audio is flowing: if the
        // choice is made while paused this can happen much later, so we watch here and not after a fixed delay.
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            speed = playbackParameters.speed
            val requested = requestedSpeed ?: return
            if (SpeedMenu.unavailable(requested, playbackParameters.speed)) {
                requestedSpeed = null
                showSpeedUnavailable()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            this@PlayerUiState.playWhenReady = playWhenReady
            // When playback resumes without other keys (e.g. play from the remote) the timer must restart, or the controls stay.
            if (playWhenReady && visible) restartHideTimer()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            this@PlayerUiState.playbackState = playbackState
        }
    }

    /** Re-reads the player state (when the listener is first added). */
    internal fun sync() {
        updateTracks(player.currentTracks)
        params = player.trackSelectionParameters
        speed = player.playbackParameters.speed
        playWhenReady = player.playWhenReady
        playbackState = player.playbackState
    }

    internal fun dispose() {
        scrubber.cancel()
        hideJob?.cancel()
        speedJob?.cancel()
    }

    private fun updateTracks(tracks: Tracks) {
        this.tracks = tracks
        audio = audioOptions(tracks)
        text = textOptions(tracks)
    }

    private fun handle(key: PlayerKey, repeat: Int): Boolean {
        // Menu items and checks are only needed with the focus on a button or in a menu: they are not computed
        // for seeks (arrows on the bar, fast forward/rewind), which arrive on every repeat.
        val menus = (focus is PlayerFocus.Button || focus is PlayerFocus.Menu) &&
            key != PlayerKey.FAST_FORWARD && key != PlayerKey.REWIND
        val ctx = InputContext(
            scrubbing = scrubTargetMs != null,
            menuSize = if (menus) PlayerButton.entries.associateWith(::menuSize) else emptyMap(),
            menuChecked = if (menus) PlayerButton.entries.associateWith(::menuChecked) else emptyMap(),
            lastButton = lastButton,
            hasError = hasError,
            tabs = tabs,
            seasonSizes = episodes?.seasonSizes.orEmpty(),
            currentSeason = episodes?.seasonIndex ?: 0,
            currentEpisode = episodes?.episodeIndex ?: -1,
            nextUp = nextUpShown,
            skip = skipShown,
            subtitleDelayRow = text.size + 1,
            keyRepeat = repeat,
        )
        val result = PlayerInput.reduce(focus, key, ctx)
        val wasInPanel = focus.inPanel
        focus = result.focus
        logPanel(wasInPanel, result.focus)
        when (val f = result.focus) {
            is PlayerFocus.Button -> lastButton = f.b
            is PlayerFocus.Menu -> lastButton = f.b
            else -> Unit
        }
        for (effect in result.effects) {
            when (effect) {
                PlayerEffect.TogglePlay -> Util.handlePlayPauseButtonAction(player)
                is PlayerEffect.Scrub -> scrub(effect.dir, repeat)
                PlayerEffect.CommitScrub -> commitScrub()
                PlayerEffect.CancelScrub -> cancelScrub()
                is PlayerEffect.Select -> select(effect.b, effect.index)
                PlayerEffect.RestartHideTimer -> restartHideTimer()
                is PlayerEffect.PlayEpisode -> onPlayEpisode(effect.season, effect.episode)
                PlayerEffect.PlayNext -> onPlayNext()
                PlayerEffect.DismissNextUp -> {
                    nextUp.dismissed = true
                    Log.i(TAG, "nextup dismissed")
                }
                PlayerEffect.SkipSegment -> skipActive?.let {
                    Log.i(TAG, "skip ${it.kind.name.lowercase()} ->end")
                    skipTracker.dismiss(it)
                    skipActive = null
                    onSeekCommit(it.endMs)
                }
                is PlayerEffect.AdjustSubtitleDelay -> adjustSubtitleDelay(effect.dir, effect.repeat)
                PlayerEffect.CommitSubtitleDelay -> onSubtitleDelayCommit(subtitleDelayMs)
                PlayerEffect.DismissSkip -> skipActive?.let {
                    skipTracker.dismiss(it)
                    skipActive = null
                    Log.i(TAG, "skip dismissed")
                }
            }
        }
        if (focus == PlayerFocus.Hidden) hideJob?.cancel()
        return result.consumed
    }

    private fun adjustSubtitleDelay(dir: Int, repeat: Int) {
        delayPressDir = if (dir < 0) -1 else 1
        delayPressTick++
        val next = SubtitleDelayRules.step(subtitleDelayMs, dir, repeat)
        if (next == subtitleDelayMs) return
        subtitleDelayMs = next
        onSubtitleDelay(next)
    }

    /** Panel opening and closing in the log (transitions only). */
    private fun logPanel(wasOpen: Boolean, now: PlayerFocus) {
        when {
            now.inPanel && !wasOpen -> Log.i(TAG, "panel open tab=${if (now is PlayerFocus.Tab) now.tab else PlayerTab.EPISODES}")
            !now.inPanel && wasOpen -> Log.i(TAG, "panel close")
        }
    }

    /** Every direction KeyDown (even repeats without a step) restarts the 700 ms confirmation timer. */
    private fun scrub(dir: Int, repeat: Int) {
        scrubber.step(dir, repeat, player.currentPosition, player.duration)
        scrubTargetMs = scrubber.targetMs
    }

    private fun commitScrub() = scrubber.commit()

    /** Seek confirmed (center key or timer expired); [target] is null if nothing was pending. */
    private fun scrubCommitted(target: Long?) {
        scrubTargetMs = null
        if (target != null) onSeekCommit(target)
        if (focus != PlayerFocus.Hidden) restartHideTimer()
    }

    private fun cancelScrub() {
        scrubber.cancel()
        scrubTargetMs = null
    }

    private fun select(b: PlayerButton, index: Int) {
        when (b) {
            PlayerButton.SPEED -> SpeedMenu.SPEEDS.getOrNull(index)?.let(::selectSpeed)
            PlayerButton.SUBTITLES -> {
                if (index == 0) {
                    selectTextOff(player)
                } else {
                    val option = text.getOrNull(index - 1) ?: return
                    selectText(player, option.override)
                }
                onTrackPicked(C.TRACK_TYPE_TEXT)
            }
            PlayerButton.AUDIO -> audio.getOrNull(index)?.let {
                selectAudio(player, it.override)
                onTrackPicked(C.TRACK_TYPE_AUDIO)
            }
            PlayerButton.ZOOM -> ZoomMode.entries.getOrNull(index)?.let { zoom = it }
        }
    }

    private fun selectSpeed(requested: Float) {
        speedJob?.cancel()
        speedUnavailable = false
        requestedSpeed = requested
        player.setPlaybackSpeed(requested)
    }

    private fun showSpeedUnavailable() {
        speedJob?.cancel()
        speedJob = scope.launch {
            speedUnavailable = true
            delay(SPEED_NOTICE_MS)
            speedUnavailable = false
        }
    }

    /** Hides the controls after 5 s, only during playback, with no menu or panel open and no pending seek. */
    private fun restartHideTimer() {
        hideJob?.cancel()
        hideJob = scope.launch {
            delay(AUTO_HIDE_MS)
            if (focus.autoHides() && playWhenReady && scrubTargetMs == null && !hasError) focus = PlayerFocus.Hidden
        }
    }

    private fun playerKey(key: Key): PlayerKey? = when (key) {
        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> PlayerKey.CENTER
        Key.DirectionLeft -> PlayerKey.LEFT
        Key.DirectionRight -> PlayerKey.RIGHT
        Key.DirectionUp -> PlayerKey.UP
        Key.DirectionDown -> PlayerKey.DOWN
        Key.Back -> PlayerKey.BACK
        Key.MediaFastForward -> PlayerKey.FAST_FORWARD
        Key.MediaRewind -> PlayerKey.REWIND
        else -> null
    }
}

/**
 * Controls state for [player]. [onSeekCommit] receives the target point of a confirmed seek
 * (700 ms after the last step, or right away with the center key); normally it records it and calls `player.seekTo`.
 */
@Composable
fun rememberPlayerUiState(
    player: Player,
    settings: PlaybackSettings = PlaybackSettings(),
    onSeekCommit: (Long) -> Unit = { player.seekTo(it) },
): PlayerUiState {
    val scope = rememberCoroutineScope()
    val state = remember(player) { PlayerUiState(player, scope, settings) }
    val latestCommit by rememberUpdatedState(onSeekCommit)
    DisposableEffect(state) {
        state.onSeekCommit = { latestCommit(it) }
        state.sync()
        player.addListener(state.listener)
        onDispose {
            player.removeListener(state.listener)
            state.dispose()
        }
    }
    return state
}
