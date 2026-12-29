@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.res.ResourcesCompat
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.ui.PlayerView
import it.homecinema.tv.R
import it.homecinema.tv.data.server.PlaybackReport
import it.homecinema.tv.data.server.ReportState
import it.homecinema.tv.data.server.reportStateOf
import it.homecinema.tv.segments.Chapter
import it.homecinema.tv.segments.ChapterRanges
import it.homecinema.tv.segments.CreditsRules
import it.homecinema.tv.segments.SegmentMix
import it.homecinema.tv.segments.SegmentQuery
import it.homecinema.tv.segments.SegmentSource
import it.homecinema.tv.segments.Segments
import it.homecinema.tv.segments.SegmentsGraph
import it.homecinema.tv.segments.SkipKind
import it.homecinema.tv.source.PlayableMedia
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.settings.LanguagePrefs
import it.homecinema.tv.ui.settings.PlaybackPrefs
import it.homecinema.tv.ui.settings.PlayerPrefs
import it.homecinema.tv.ui.settings.SubtitlePrefs
import it.homecinema.tv.user.WatchRules
import it.homecinema.tv.user.model.TrackChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

private const val TAG = "FilmPerf"

// Byte limit: with a high-bitrate 4K file, limiting only the time would exhaust memory.
private const val BUFFER_BYTES = 64 * 1024 * 1024

// Media3 1.9 starts with 1 s of buffer (2 s after a pause): too little for a 4K file at 35 Mbps over Wi-Fi,
// especially when resuming mid-file. The 64 MB cap still limits memory and, with
// prioritizeTimeOverSizeThresholds = false, playback starts anyway once the cap is reached.
private const val MIN_BUFFER_MS = 50_000
private const val BUFFER_FOR_PLAYBACK_MS = 3_000
private const val BUFFER_AFTER_REBUFFER_MS = 6_000

/** How far the subtitles move up (fraction of the screen height) when the controls appear. */
private const val SUBTITLE_LIFT = 0.18f

/** How often the position is reported during playback. */
private const val PROGRESS_INTERVAL_MS = 15_000L

/** How often the server's report looks at a playing file; it sends less often (see [PlaybackReport]). */
private const val REPORT_TICK_MS = 1_000L

/** Limit for each source of segments that is asked over the network (server, online lookup). */
private const val SEGMENT_TIMEOUT_MS = 5_000L

/**
 * [media]: what is played; a new [PlayableMedia.key] creates a new player. [path]: the file inside its source, for the
 * file name and the episode switch.
 * [startPositionMs]: starting position (0 = from the beginning). [onProgress] (position, duration in ms):
 * called every 15 s during playback, on pause, when the app goes to the background and on close;
 * only after the file has been ready at least once and with a known duration.
 * [savedTracks]: audio and subtitle language to reapply as soon as the tracks are known.
 * [onTracksChosen]: called when the user changes audio or subtitles from the player.
 * [info]: title, episode line, logo and plot for the controls and the panel; null = file opened from the
 * Browser (the file name is shown, with no panel).
 * [episodes]: episodes of the series (null for movies and files from the Browser): "Episodes" tab and "Next
 * episode". [onPlayEpisode]: called to switch to another episode (from the tab or at the end of the file); whoever
 * receives it replaces this screen with a new one for that file, so a new player is created.
 * [originalLanguage]: the title's original language according to TMDb, null if unknown.
 * [removed] emits when the drive holding the file is taken out, and [isRemoved] says whether it, or the server, is
 * gone (asked at the start and on a player error). The player is then released at once: [onSaveNow] is called when
 * the last position has been reported, before the release, and [onRemoved] afterwards with the position that was
 * saved, or null if none was.
 * [report]: tells the file's server what is played; null where nothing is to be told. The one given with a player
 * stays with it.
 * [onFileGone]: the server no longer has the file (on opening or mid-file); whoever receives it leaves the player and
 * says so, and no error card is shown. Null: the error card, as for any other error.
 */
@Composable
fun PlayerScreen(
    media: PlayableMedia,
    path: String,
    fileSize: Long,
    startPositionMs: Long = 0L,
    onProgress: ((Long, Long) -> Unit)? = null,
    savedTracks: TrackChoice? = null,
    onTracksChosen: ((TrackChoice) -> Unit)? = null,
    info: PlaybackInfo? = null,
    episodes: PlayerEpisodes? = null,
    onPlayEpisode: ((EpisodeUi) -> Unit)? = null,
    segmentQuery: SegmentQuery? = null,
    originalLanguage: String? = null,
    removed: Flow<Unit>? = null,
    isRemoved: (suspend () -> Boolean)? = null,
    onRemoved: (savedMs: Long?) -> Unit = {},
    onSaveNow: () -> Unit = {},
    report: PlaybackReport? = null,
    onFileGone: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current as ComponentActivity
    var error by remember { mutableStateOf<String?>(null) }
    var audioUnsupported by remember { mutableStateOf(false) }
    // Always read up to date: changes of the callback must not recreate the player.
    val progressCallback by rememberUpdatedState(onProgress)
    val tracksCallback by rememberUpdatedState(onTracksChosen)
    // Read when the tracks arrive (the user state may finish loading after the file is opened) and only once:
    // saving a new choice must not reapply it.
    val latestSavedTracks by rememberUpdatedState(savedTracks)
    // They change on every progress save: always read up to date by the player handlers.
    val latestEpisodes by rememberUpdatedState(episodes)
    val latestPlayEpisode by rememberUpdatedState(onPlayEpisode)
    val removedCallback by rememberUpdatedState(onRemoved)
    val saveNowCallback by rememberUpdatedState(onSaveNow)
    val fileGoneCallback by rememberUpdatedState(onFileGone)
    // Needed for the format (resizeMode) and subtitles; the view never takes focus.
    var playerView by remember { mutableStateOf<PlayerView?>(null) }

    // Subtitle look: read once per player (changes in Settings apply to the next playback).
    val subtitleStyle = remember(media.key) { SubtitlePrefs.load(context) }

    // Autoplay, countdown and skip step of the profile: read once per player, like the subtitle look.
    val playbackSettings = remember(media.key) { PlaybackPrefs.load(context) }

    // Audio and subtitle preference of the profile, also read once per player.
    val trackPreference = remember(media.key) {
        val settings = PlaybackPrefs.loadTracks(context)
        TrackPreference(settings, settings.subtitleLanguage(LanguagePrefs.effectiveLocale(context).language))
    }

    // The text renderers are wrapped to shift subtitles in time (see OffsetTextRenderer).
    val renderersFactory = remember(media.key) {
        KinoraRenderersFactory(context).apply {
            setEnableDecoderFallback(true)
            // System decoders first (and AC3 direct output); FFmpeg only if they are missing, as for DTS.
            setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        }
    }

    val player = remember(media.key) {
        ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(context)
                    .setDataSourceFactory(media.factory),
            )
            .setLoadControl(
                DefaultLoadControl.Builder()
                    // Generic methods only: mixed with the "ForStreaming"/"ForLocalPlayback" ones, the local values would stop following them.
                    .setBufferDurationsMs(MIN_BUFFER_MS, MIN_BUFFER_MS, BUFFER_FOR_PLAYBACK_MS, BUFFER_AFTER_REBUFFER_MS)
                    .setTargetBufferBytes(BUFFER_BYTES)
                    .setPrioritizeTimeOverSizeThresholds(false)
                    .build(),
            )
            .build()
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true,
                )
                addAnalyticsListener(PlaybackLog(fileSize))
            }
    }

    // Once the drive is gone the player is released and must not be touched again.
    var gone by remember(player) { mutableStateOf(false) }
    val closer = remember(player) { PlayerCloser() }

    /** Hands the subtitle delay to the text renderers (no seek: it takes effect on the next frame). */
    fun sendSubtitleDelay(ms: Int) {
        for (renderer in renderersFactory.textRenderers) {
            runCatching {
                player.createMessage(renderer)
                    .setType(OffsetTextRenderer.MSG_SET_OFFSET)
                    .setPayload(ms * 1000L)
                    .send()
            }
        }
    }

    // Compose controls (virtual focus): the accumulated seek is confirmed with a single seekTo.
    val ui = rememberPlayerUiState(player, playbackSettings) {
        Log.i(TAG, "seek commit ${player.currentPosition}->$it")
        player.seekTo(it)
    }

    // Before READY the position may be that of the requested seek and the duration unknown: nothing is reported.
    var readyOnce by remember(player) { mutableStateOf(false) }
    // finished: the switch to the next episode comes from "Next episode" (OK or end of file): the episode is marked
    // as watched with a final end-of-file progress, even if more than 10% remains (e.g. OK in the last 40 s of
    // a short file). switching: the switch has already started (a second OK must not repeat it).
    val switch = remember(player) { EpisodeSwitch() }
    fun reportProgress() {
        if (gone) return
        val callback = progressCallback ?: return
        val duration = player.duration
        if (!readyOnce || duration == C.TIME_UNSET || duration <= 0) return
        callback(if (switch.finished) duration else player.currentPosition.coerceIn(0L, duration), duration)
    }

    val reporting = remember(player) { report }

    /** The position to report and the duration, or null while they are not to be trusted. */
    fun reportable(position: Long): Pair<Long, Long>? {
        val duration = player.duration
        if (gone || !readyOnce || duration == C.TIME_UNSET || duration <= 0) return null
        return (if (switch.finished) duration else position.coerceIn(0L, duration)) to duration
    }

    /** Tells the server the state the player is in, or [state]. */
    fun reportState(state: ReportState? = reportStateOf(player.playbackState, player.isPlaying, player.playWhenReady)) {
        val to = reporting ?: return
        if (state == null) return
        val (position, duration) = reportable(player.currentPosition) ?: return
        to.update(state, position, duration)
    }

    /** Switches to [next]: the screen is replaced (onDispose saves the last progress). */
    fun switchTo(next: EpisodeUi, how: String, finished: Boolean) {
        // Same file (rare case): the screen would not be recreated and the switch would stay stuck.
        if (switch.switching || next.file.path == path) return
        val current = latestEpisodes?.current
        val play = latestPlayEpisode ?: return
        switch.switching = true
        switch.finished = finished
        if (finished && current != null) Log.i(TAG, "progress finished ${PlayerEpisodes.logCode(current)}")
        Log.i(TAG, "$how ${current?.let { PlayerEpisodes.logCode(it) }}->${PlayerEpisodes.logCode(next)}")
        play(next)
    }

    // Skip intro / recap and end credits: once the duration is known, they come from the file's chapters (read over
    // SMB, once), from the file's server where it marks them, and from the online database. Each source publishes on
    // its own as soon as it answers, so a fast answer never waits for a slow SMB read. The (non-interruptible) chapter
    // read has no timeout: a late result is still merged in while this effect is active; the server and the online
    // lookup are limited to SEGMENT_TIMEOUT_MS each.
    LaunchedEffect(player) {
        snapshotFlow { readyOnce }.first { it }
        val duration = player.duration
        if (duration <= 0 || duration == C.TIME_UNSET) return@LaunchedEffect
        val online = PlayerPrefs.onlineSegments(context)
        val mix = SegmentMix()
        var creditsSource: SegmentSource? = null
        suspend fun publish() {
            // Ranges must never leak to another episode: only publish while this player's effect is alive.
            if (!currentCoroutineContext().isActive) return
            val result = mix.result(duration, media.skipsIntros)
            ui.skipRanges = result.ranges
            Log.i(
                TAG,
                "skip ranges count=${result.ranges.size} " +
                    "intro=${result.introSource.label} recap=${result.recapSource.label}",
            )
            ui.credits = result.credits
            if (result.creditsSource != creditsSource) {
                creditsSource = result.creditsSource
                Log.i(TAG, "credits src=${result.creditsSource.label}")
            }
        }
        coroutineScope {
            launch {
                val chapters = withContext(Dispatchers.IO) {
                    try {
                        media.readChapters()
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        emptyList<Chapter>()
                    }
                }
                mix.chapterRanges = ChapterRanges.from(chapters, duration)
                mix.chapterCredits = CreditsRules.fromChapters(chapters, duration)
                publish()
            }
            if (segmentQuery != null && online) {
                launch {
                    val found = withContext(Dispatchers.IO) {
                        withTimeoutOrNull(SEGMENT_TIMEOUT_MS) {
                            try {
                                SegmentsGraph.client(context).lookup(segmentQuery)
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Segments()
                            }
                        } ?: Segments()
                    }
                    mix.online = found
                    publish()
                }
            }
            // Films, specials and a turned off online database included.
            media.readServerSegments?.let { read ->
                launch {
                    val found = withTimeoutOrNull(SEGMENT_TIMEOUT_MS) {
                        try {
                            read()
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            null
                        }
                    }
                    if (found == null) {
                        Log.i(TAG, "server segments failed")
                        return@launch
                    }
                    Log.i(
                        TAG,
                        "server segments ok intro=${found.skips.count { it.kind == SkipKind.INTRO }} " +
                            "recap=${found.skips.count { it.kind == SkipKind.RECAP }} outro=${found.credits.size}",
                    )
                    mix.server = found
                    publish()
                }
            }
        }
    }

    LaunchedEffect(player) {
        while (true) {
            delay(PROGRESS_INTERVAL_MS)
            if (!gone && player.isPlaying) reportProgress()
        }
    }

    if (reporting != null) {
        LaunchedEffect(player) {
            while (true) {
                delay(REPORT_TICK_MS)
                if (!gone) reportState()
            }
        }
    }

    DisposableEffect(player) {
        // Playback starts here and not when the player is created: when switching episode the new screen is composed
        // before the old one is closed, so the old player releases decoders and file before the new one opens them.
        Log.i(TAG, "play start=${startPositionMs}ms size=${fileSize / 1_000_000}MB")
        player.setMediaItem(MediaItem.fromUri(media.uri))
        // Before any preference: what "as the file does it" means for subtitles.
        val fileParams = player.trackSelectionParameters
        val preferred = preferenceParams(fileParams, trackPreference.settings, originalLanguage)
        if (preferred != player.trackSelectionParameters) player.trackSelectionParameters = preferred
        player.prepare()
        if (startPositionMs > 0) player.seekTo(startPositionMs)
        player.playWhenReady = true
        // Track choice: the saved one and the profile's preference are applied on the first known tracks; after
        // that only what the user changes is saved (parameters different from the ones set here).
        var tracksRestored = false
        var lastParams = player.trackSelectionParameters
        var choice: TrackChoice? = null
        val listener = object : Player.Listener {
            override fun onPlayerError(playbackError: PlaybackException) {
                // A local file's cause names the file, a server's the host: for those only the code is logged.
                val namesPlace = isRemoved != null || media.serverLost != null
                Log.e(TAG, "player error ${playbackError.errorCodeName}", playbackError.takeIf { !namesPlace })
                reportState(ReportState.STOPPED)
                val fileGone = fileGoneCallback
                if (playbackError.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND && fileGone != null) {
                    fileGone()
                } else {
                    error = playbackError.errorCodeName
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    )
                ) {
                    reportState()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason != Player.DISCONTINUITY_REASON_SEEK) return
                val (position, duration) = reportable(newPosition.positionMs) ?: return
                reporting?.seek(position, duration)
            }

            override fun onTracksChanged(tracks: Tracks) {
                audioUnsupported = tracks.containsType(C.TRACK_TYPE_AUDIO) &&
                    !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)
                if (!tracksRestored && !tracks.isEmpty) {
                    tracksRestored = true
                    choice = latestSavedTracks
                    val reselect = applyTracks(player, choice, trackPreference)
                    Log.i(TAG, "tracks restored $choice reselect=$reselect")
                    // The saved delay carries over to the next episode of the series.
                    val delay = choice?.textDelayMs ?: 0
                    if (delay != 0) {
                        ui.restoreSubtitleDelay(delay)
                        sendSubtitleDelay(ui.subtitleDelayMs)
                        Log.i(TAG, "subtitle delay restored ${"%+d".format(delay)}ms")
                    }
                    // The parameter change just made arrives later: equal to these, it does not count as a choice.
                    lastParams = player.trackSelectionParameters
                }
            }

            // The choice is derived from the parameters as soon as they change: if the selection stays the same (e.g. "None" with
            // subtitles already off) the tracks do not change and onTracksChanged would not fire.
            override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
                if (!tracksRestored) return
                val changed = changedTrackTypes(lastParams, parameters)
                lastParams = parameters
                var next = choice
                if (C.TRACK_TYPE_AUDIO in changed) next = TrackChoices.withAudio(next, chosenAudio(parameters))
                if (C.TRACK_TYPE_TEXT in changed) {
                    val (text, off) = chosenText(parameters)
                    next = TrackChoices.withText(next, text, off)
                }
                if (next != null && next != choice) {
                    choice = next
                    Log.i(TAG, "tracks chosen $next")
                    tracksCallback?.invoke(next)
                }
                // With no subtitle choice for the title, the profile's rules follow the new audio language.
                if (C.TRACK_TYPE_AUDIO in changed && followsAudio(choice)) {
                    val audio = chosenAudio(parameters) ?: return
                    subtitlesForAudio(parameters, fileParams, player.currentTracks, audio.language, trackPreference)?.let {
                        player.trackSelectionParameters = it
                        // Not the user's doing: it must not be saved.
                        lastParams = player.trackSelectionParameters
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    readyOnce = true
                    // The player has recovered (e.g. after a new prepare): the error card must not stay.
                    error = null
                }
                // End of file: with a next episode it switches by itself, unless the card was dismissed with Back or the
                // panel is open (the controls show); with autoplay off the card is left there for OK. It never arrives in the background (stop() goes to IDLE).
                if (playbackState == Player.STATE_ENDED) {
                    val next = latestEpisodes?.next
                    val action = EndAction.of(
                        hasNext = next != null,
                        autoplay = ui.autoplayNext,
                        dismissed = ui.nextUpDismissed,
                        panelOpen = ui.panelOpen,
                        delayAdjusting = ui.delayAdjusting,
                        error = error != null,
                    )
                    when (action) {
                        EndAction.PLAY_NEXT -> next?.let { switchTo(it, "next episode auto", finished = true) }
                        EndAction.OFFER_NEXT -> ui.yieldToNextUp()
                        EndAction.SHOW_CONTROLS -> ui.show()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // Pause (also a buffer wait: one extra save does no harm).
                if (!isPlaying) reportProgress()
            }
        }
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                player.pause()
                reportProgress()
                reportState(ReportState.STOPPED)
                // In the background decoders, the SMB file and memory are released; stop() keeps position and tracks.
                Log.i(TAG, "player stop on background pos=${player.currentPosition}")
                player.stop()
            }

            override fun onStart(owner: LifecycleOwner) {
                // addObserver calls onStart right away: the freshly created player is not in IDLE and is left alone.
                if (player.playbackState == Player.STATE_IDLE && error == null) {
                    Log.i(TAG, "player resume prepare pos=${player.currentPosition}")
                    player.prepare()
                    ui.show()
                }
            }
        }
        // Play/pause and fast forward/rewind also work with the controls hidden.
        val keyHandler: (KeyEvent) -> Boolean = handler@{ event ->
            if (!PlayerKeyRouter.isMediaKey(event.keyCode)) return@handler false
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    // Every repeat goes to the accumulator (one step every 3, a single seekTo at the end) and shows the bar.
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND ->
                        ui.onMediaKey(event.keyCode, event.repeatCount)
                    // With the error card showing, play/pause does nothing: from IDLE it would prepare the file again.
                    else -> if (event.repeatCount == 0 && error == null) {
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_MEDIA_PLAY -> Util.handlePlayButtonAction(player)
                            KeyEvent.KEYCODE_MEDIA_PAUSE -> Util.handlePauseButtonAction(player)
                            else -> Util.handlePlayPauseButtonAction(player)
                        }
                        // While paused the controls show where we are; when playback resumes they stay as they are.
                        if (!player.playWhenReady) ui.show()
                    }
                }
            }
            true
        }
        ui.onSubtitleDelay = ::sendSubtitleDelay
        // Leaving the adjust mode: the delay is saved with the track choice (files from the Browser have no saved
        // choice: the delay holds for this playback only).
        ui.onSubtitleDelayCommit = commit@{ ms ->
            if (choice == null && ms == 0) return@commit
            val next = TrackChoices.withDelay(choice, ms)
            if (next == choice) return@commit
            choice = next
            Log.i(TAG, "subtitle delay ${"%+d".format(ms)}ms")
            tracksCallback?.invoke(next)
        }
        // A menu pick is remembered even when it is what the profile had already selected (no parameter changes).
        ui.onTrackPicked = picked@{ type ->
            if (!tracksRestored) return@picked
            val next = pickedChoice(choice, type, player.trackSelectionParameters)
            if (next == choice) return@picked
            choice = next
            Log.i(TAG, "tracks chosen $next")
            tracksCallback?.invoke(next)
        }
        ui.onPlayEpisode = { season, episode ->
            latestEpisodes?.episodeAt(season, episode)?.let { switchTo(it, "episode switch tab", finished = false) }
        }
        ui.onPlayNext = { latestEpisodes?.next?.let { switchTo(it, "next episode button", finished = true) } }
        // The countdown ran out during the credits: the same switch as at the end of the file.
        ui.onAutoNext = { latestEpisodes?.next?.let { switchTo(it, "next episode auto", finished = true) } }
        PlayerKeyRouter.handler = keyHandler
        player.addListener(listener)
        activity.lifecycle.addObserver(observer)
        var released = false
        // Returns the position that reached the history, null if none did.
        fun release(driveGone: Boolean = false): Long? {
            if (released) return null
            released = true
            if (PlayerKeyRouter.handler === keyHandler) PlayerKeyRouter.handler = null
            // Leaving the screen while adjusting the delay: it is saved anyway.
            if (ui.delayAdjusting) ui.onSubtitleDelayCommit(ui.subtitleDelayMs)
            activity.lifecycle.removeObserver(observer)
            player.removeListener(listener)
            reportProgress()
            reportState(ReportState.STOPPED)
            if (driveGone) saveNowCallback()
            val saved = savedPosition(
                hasHistory = progressCallback != null,
                ready = readyOnce,
                positionMs = if (switch.finished) player.duration else player.currentPosition,
                durationMs = player.duration,
            )
            Log.i(TAG, "player release pos=${player.currentPosition}")
            media.close()
            player.release()
            return saved
        }
        closer.onRemoved = {
            if (!released) {
                playerView?.player = null
                val saved = release(driveGone = true)
                gone = true
                removedCallback(saved)
            }
        }
        onDispose {
            closer.onRemoved = {}
            release()
        }
    }

    // Immediate: the player is released while the removal is being announced, also with the app in the background.
    LaunchedEffect(player) {
        withContext(Dispatchers.Main.immediate) { removed?.collect { closer.onRemoved() } }
    }
    // For a server, [isRemoved] only reads what the reading has found.
    // A pulled drive can fail the reading before it is announced, or have gone before this screen was listening.
    LaunchedEffect(player, error) {
        if (isRemoved?.invoke() == true) closer.onRemoved()
    }
    if (gone) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }

    // Panel tabs: none for files from the Browser; Info for all the others; Episodes with a series.
    val tabs = when {
        info == null -> emptyList()
        episodes != null -> listOf(PlayerTab.INFO, PlayerTab.EPISODES)
        else -> listOf(PlayerTab.INFO)
    }
    SideEffect {
        ui.tabs = tabs
        ui.episodes = episodes
    }
    // Only with a next episode: the ticker is not needed for movies and the last episode.
    NextUpTicker(player, ui, enabled = episodes?.next != null)
    SkipTicker(player, ui)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                // PlayerView uses SurfaceView, which is required for HDR and Dolby Vision.
                // Media3 controls turned off: PlayerOverlay draws them. The view never takes focus, so
                // all keys reach the Compose overlay and the SurfaceView cannot steal them.
                (LayoutInflater.from(viewContext).inflate(R.layout.player_surface, null) as PlayerView)
                    .apply {
                        // Kinora's own style replaces the system caption style.
                        subtitleView?.applyKinoraStyle(subtitleStyle, ResourcesCompat.getFont(viewContext, R.font.inter_semibold))
                        keepScreenOn = true
                        isFocusable = false
                        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        playerView = this
                    }
            },
            update = { view -> view.player = player },
            onRelease = {
                it.player = null
                playerView = null
            },
        )
        // Back: with a menu, controls or a pending seek the overlay consumes it (KeyDown and KeyUp); with the controls
        // hidden it goes on to the activity and FilmApp's BackHandler closes the video. Notices and error: in the overlay.
        PlayerOverlay(
            player = player,
            ui = ui,
            info = info ?: PlaybackInfo.file(path),
            error = error,
            audioUnsupported = audioUnsupported,
            onZoom = { playerView?.resizeMode = it.resizeMode },
            fromBrowser = info == null,
        )
    }
    // With the controls visible the subtitles move up above the bar; hidden, they go back to the normal place; with the
    // panel open they disappear (the panel takes up the lower part of the screen).
    // Read as derived state: it recomposes only when it changes, not on every key or seek step.
    val controlsVisible by remember(ui) { derivedStateOf { ui.visible } }
    val panelOpen by remember(ui) { derivedStateOf { ui.panelOpen } }
    // In the delay adjust mode the controls are off: the subtitles go back to the normal place, but stay visible.
    val delayAdjusting by remember(ui) { derivedStateOf { ui.delayAdjusting } }
    LaunchedEffect(controlsVisible, panelOpen, delayAdjusting, playerView) {
        // The whole view is moved: the bottom margin does not move image subtitles (PGS), which have
        // their own position. Screen height is used because the view may not be measured yet.
        playerView?.let { view ->
            val lift = if (controlsVisible && !delayAdjusting) SUBTITLE_LIFT * view.resources.displayMetrics.heightPixels else 0f
            view.subtitleView?.translationY = -lift
            view.subtitleView?.alpha = if (panelOpen) 0f else 1f
        }
    }
}

/** The position that [positionMs] left in the history, to tell the user; null if none. */
fun savedPosition(hasHistory: Boolean, ready: Boolean, positionMs: Long, durationMs: Long): Long? {
    if (!hasHistory || !ready || durationMs <= 0) return null
    val outcome = WatchRules.onPosition(positionMs.coerceIn(0L, durationMs), durationMs)
    return (outcome as? WatchRules.Outcome.Keep)?.positionMs
}

/** Releases the player before its screen goes away: set while there is a player to release. */
private class PlayerCloser {
    var onRemoved: () -> Unit = {}
}

/** State of the switch to another episode (see [PlayerScreen]). */
private class EpisodeSwitch {
    var finished = false
    var switching = false
}

/** Data useful for the 4K test: decoders, formats, dropped frames and stalls. */
private class PlaybackLog(private val fileSize: Long) : AnalyticsListener {
    private val createdMs = android.os.SystemClock.elapsedRealtime()
    private var wasReady = false
    private var rebuffers = 0
    private var dropped = 0

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        Log.i(TAG, "video decoder $decoderName")
    }

    override fun onAudioDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        Log.i(TAG, "audio decoder $decoderName")
    }

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        Log.i(
            TAG,
            "video ${format.sampleMimeType} ${format.codecs} ${format.width}x${format.height} " +
                "fps=${format.frameRate} color=${format.colorInfo}",
        )
    }

    override fun onAudioInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        Log.i(TAG, "audio ${format.sampleMimeType} channels=${format.channelCount}")
    }

    override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
        tracks.groups.forEach { group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                Log.i(
                    TAG,
                    "track type=${group.type} ${format.sampleMimeType} lang=${format.language} " +
                        "supported=${group.isTrackSupported(i)} selected=${group.isTrackSelected(i)}",
                )
            }
        }
    }

    override fun onDroppedVideoFrames(
        eventTime: AnalyticsListener.EventTime,
        droppedFrames: Int,
        elapsedMs: Long,
    ) {
        dropped += droppedFrames
        Log.i(TAG, "dropped=$droppedFrames total=$dropped")
    }

    // Shows the attempts ExoPlayer retries on its own. Only the error type, no paths.
    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: IOException,
        wasCanceled: Boolean,
    ) {
        Log.i(TAG, "load error ${error.javaClass.simpleName} cancel=$wasCanceled")
    }

    override fun onBandwidthEstimate(
        eventTime: AnalyticsListener.EventTime,
        totalLoadTimeMs: Int,
        totalBytesLoaded: Long,
        bitrateEstimate: Long,
    ) {
        Log.i(TAG, "bandwidth estimate ${bitrateEstimate / 1_000_000} Mbps")
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        if (state == Player.STATE_BUFFERING && wasReady) rebuffers++
        if (state == Player.STATE_READY) {
            wasReady = true
            val duration = eventTime.timeline.takeIf { !it.isEmpty }
                ?.getWindow(eventTime.windowIndex, androidx.media3.common.Timeline.Window())
                ?.durationMs ?: C.TIME_UNSET
            if (duration > 0) {
                Log.i(TAG, "average file bitrate ${fileSize * 8 / duration / 1000} Mbps")
            }
        }
        Log.i(
            TAG,
            "state=$state t=${eventTime.realtimeMs - createdMs}ms pos=${eventTime.currentPlaybackPositionMs}ms " +
                "buffered=${eventTime.totalBufferedDurationMs}ms rebuffers=$rebuffers",
        )
    }

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        // The wait after an intentional seek does not count as a stall.
        if (reason == Player.DISCONTINUITY_REASON_SEEK) wasReady = false
    }
}
