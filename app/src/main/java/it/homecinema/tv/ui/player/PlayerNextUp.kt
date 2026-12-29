package it.homecinema.tv.ui.player

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import it.homecinema.tv.R
import it.homecinema.tv.segments.CreditsRules
import it.homecinema.tv.segments.EndCredits
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.detail.DetailLogic
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.PopupGlass
import it.homecinema.tv.ui.theme.Raised
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.min

/** How often to check whether the file is in its last seconds, and to update the countdown. */
private const val TICK_MS = 500L

private const val CARD_FADE_MS = 220

private val STILL_WIDTH = 160.dp
private val STILL_HEIGHT = 90.dp

/**
 * When the "Next episode" card appears: shortly after the end credits start ([armedAt]); if they are not known,
 * in the last `leadMs` of the file (the profile's countdown, [LEAD_MS]
 * by default), or in the last tenth if that is shorter. Pure functions over the player's position and duration in milliseconds.
 */
internal object NextUpRules {
    const val LEAD_MS = 40_000L

    /** How far ahead of the end the card appears on a file [durationMs] long. */
    fun lead(durationMs: Long, leadMs: Long = LEAD_MS): Long = min(leadMs, durationMs / 10)

    /** Unknown ([C.TIME_UNSET]) or zero duration: never. */
    fun armed(positionMs: Long, durationMs: Long, leadMs: Long = LEAD_MS): Boolean =
        durationMs > 0 && durationMs != C.TIME_UNSET && durationMs - positionMs <= lead(durationMs, leadMs)

    /** Whether the card is due: shortly after the credits start, or, if they are not known, as [armed]. */
    fun armedAt(positionMs: Long, durationMs: Long, leadMs: Long = LEAD_MS, credits: EndCredits? = null): Boolean =
        if (credits != null && durationMs > 0) {
            positionMs >= credits.startMs + CreditsRules.CARD_DELAY_MS
        } else {
            armed(positionMs, durationMs, leadMs)
        }

    /** Position from which [armedAt] is true; [durationMs] must be known. */
    fun cardStart(durationMs: Long, leadMs: Long = LEAD_MS, credits: EndCredits? = null): Long =
        if (credits != null) credits.startMs + CreditsRules.CARD_DELAY_MS else durationMs - lead(durationMs, leadMs)

    /** Seconds left until the end, rounded up (never negative). */
    fun secondsLeft(positionMs: Long, durationMs: Long): Int =
        if (durationMs <= 0) 0 else ((durationMs - positionMs + 999) / 1000).coerceAtLeast(0).toInt()
}

/** Countdown of the card during the credits, fed with real time: it only moves while [tick] is told to count. */
internal class NextUpCountdown(private val totalMs: Long) {
    private var elapsedMs = 0L
    private var fired = false

    /** Whole seconds still to go, rounded up. */
    val secondsRemaining: Int get() = ((totalMs - elapsedMs + 999) / 1000).coerceAtLeast(0).toInt()

    /**
     * Adds [deltaRealtimeMs] if [counting]; a gap over [MAX_STEP_MS] (the app was suspended) is ignored.
     * True only on the call that makes the countdown run out.
     */
    fun tick(deltaRealtimeMs: Long, counting: Boolean): Boolean {
        if (!counting || fired || deltaRealtimeMs <= 0 || deltaRealtimeMs > MAX_STEP_MS) return false
        elapsedMs += deltaRealtimeMs
        fired = elapsedMs >= totalMs
        return fired
    }

    fun reset() {
        elapsedMs = 0L
        fired = false
    }

    private companion object {
        const val MAX_STEP_MS = 2_000L
    }
}

/**
 * When the card is due, whether it was dismissed, its countdown and the early switch. It knows nothing about the
 * player or the controls: PlayerUiState says what is on screen.
 */
internal class NextUpState(private val leadMs: Long, private val autoplay: Boolean) {
    /** End credits of the episode, set once they are known (they may arrive while the card is already up). */
    var credits: EndCredits? = null

    var armed by mutableStateOf(false)
        private set

    /** Dismissed with Back: no automatic switch until the position goes back before the card. */
    var dismissed by mutableStateOf(false)

    /** Seconds on the card; null = no countdown line (the end of the file is waited for and is still far). */
    var seconds by mutableStateOf<Int?>(null)
        private set

    private val countdown = NextUpCountdown(leadMs)

    /** Where the card last appeared; it stays while late credits move the start further on. */
    private var cardFromMs = Long.MAX_VALUE

    /**
     * [deltaRealtimeMs] after the previous call. [unobstructed]: no controls, seek or error in the way of the
     * card. True once, when the countdown of an early switch runs out: the next episode is due.
     */
    fun update(positionMs: Long, durationMs: Long, deltaRealtimeMs: Long, isPlaying: Boolean, unobstructed: Boolean): Boolean {
        // Read before arming: the time just gone by only counts if the card was already there.
        val wasShown = armed && !dismissed
        armed = NextUpRules.armedAt(positionMs, durationMs, leadMs, credits)
        if (armed) {
            cardFromMs = NextUpRules.cardStart(durationMs, leadMs, credits)
        } else {
            // Going back within the file the card can reappear, with a full countdown. A card only taken away by
            // credits that start later stays dismissed.
            if (positionMs < cardFromMs) dismissed = false
            countdown.reset()
        }
        val left = NextUpRules.secondsLeft(positionMs, durationMs)
        if (credits?.switchEarly != true) {
            seconds = left.takeIf { NextUpRules.armed(positionMs, durationMs, leadMs) }
            return false
        }
        val counting = wasShown && armed && !dismissed && unobstructed && isPlaying && autoplay
        val expired = countdown.tick(deltaRealtimeMs, counting)
        seconds = minOf(countdown.secondsRemaining, left)
        return expired
    }
}

/** What to do when the file ends. */
internal enum class EndAction {
    /** The next episode starts by itself. */
    PLAY_NEXT,

    /** Autoplay off: the "Next episode" card stays, so that OK starts it. */
    OFFER_NEXT,
    SHOW_CONTROLS,
    ;

    companion object {
        fun of(
            hasNext: Boolean,
            autoplay: Boolean,
            dismissed: Boolean,
            panelOpen: Boolean,
            delayAdjusting: Boolean,
            error: Boolean,
        ): EndAction = when {
            !hasNext || dismissed || panelOpen || error -> SHOW_CONTROLS
            !autoplay -> OFFER_NEXT
            delayAdjusting -> SHOW_CONTROLS
            else -> PLAY_NEXT
        }
    }
}

/**
 * Checks every 500 ms whether the card is due and moves its countdown ([PlayerUiState.updateNextUp]); it stops (and
 * resets) when there is no next episode ([enabled] false: movie, last episode).
 */
@Composable
internal fun NextUpTicker(player: Player, ui: PlayerUiState, enabled: Boolean) {
    LaunchedEffect(player, enabled) {
        if (!enabled) {
            ui.updateNextUp(0L, C.TIME_UNSET)
            return@LaunchedEffect
        }
        var last = SystemClock.elapsedRealtime()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            ui.updateNextUp(player.currentPosition, player.duration, now - last, player.isPlaying)
            last = now
            delay(TICK_MS)
        }
    }
}

/**
 * "Next episode" card at the bottom right (with a countdown if the next episode starts by itself), visible with the controls hidden
 * ([PlayerUiState.nextUpShown]). OK starts the episode right away, Back removes the card and stops the
 * automatic switch (see [PlayerInput]); while paused the countdown stays still. The seconds come from
 * [PlayerUiState.nextUpSeconds].
 */
@Composable
internal fun NextUpCard(ui: PlayerUiState, modifier: Modifier = Modifier) {
    val fmt = rememberFormatStrings()
    // During the closing fade the last proposed episode is still needed.
    val last = remember { arrayOfNulls<EpisodeUi>(1) }
    val episodes = ui.episodes
    episodes?.next?.let { last[0] = it }
    AnimatedVisibility(
        visible = ui.nextUpShown,
        enter = fadeIn(tween(CARD_FADE_MS)),
        exit = fadeOut(tween(CARD_FADE_MS)),
        modifier = modifier,
    ) {
        val next = episodes?.next ?: last[0] ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(18.dp)
        Row(
            Modifier
                .background(PopupGlass, shape)
                .border(1.dp, GlassStroke, shape)
                .padding(12.dp),
        ) {
            NextStill(next, episodes?.fallbackImageUrl)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.width(200.dp).height(STILL_HEIGHT)) {
                Text(
                    stringResource(R.string.player_next_title).uppercase(Locale.ROOT),
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
                    color = Light.copy(alpha = 0.55f),
                    maxLines = 1,
                )
                Text(
                    DetailLogic.episodeHeadline(next, fmt),
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                    color = Light,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val seconds = ui.nextUpSeconds
                if (ui.autoplayNext && seconds != null) {
                    Text(
                        stringResource(R.string.player_next_countdown, seconds),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"),
                        color = Light.copy(alpha = 0.8f),
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                // Shows that OK starts the episode: the pill is not a button, the focus stays virtual.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.height(24.dp).background(Light, CircleShape).padding(horizontal = 12.dp),
                ) {
                    Text(
                        stringResource(R.string.player_next_play),
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = Dark,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** The episode still (160x90 dp), or the series backdrop if missing. */
@Composable
private fun NextStill(next: EpisodeUi, fallbackImageUrl: String?) {
    val shape = RoundedCornerShape(8.dp)
    val url = next.stillUrl ?: fallbackImageUrl
    val context = LocalPlatformContext.current
    val density = LocalDensity.current
    val wPx = with(density) { STILL_WIDTH.roundToPx() }
    val hPx = with(density) { STILL_HEIGHT.roundToPx() }
    Box(Modifier.size(STILL_WIDTH, STILL_HEIGHT).clip(shape).background(Raised)) {
        if (url != null) {
            val request = remember(url, wPx, hPx) { ImageRequest.Builder(context).data(url).size(wPx, hPx).build() }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(STILL_WIDTH, STILL_HEIGHT),
            )
        }
    }
}
