package it.homecinema.tv.ui.player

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
import androidx.compose.runtime.mutableIntStateOf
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
 * When the "Next episode" card appears: in the last [LEAD_MS] of the file, or in the last tenth if
 * the file is shorter than 400 s. Pure functions over the player's position and duration in milliseconds.
 */
internal object NextUpRules {
    const val LEAD_MS = 40_000L

    /** How far ahead of the end the card appears on a file [durationMs] long. */
    fun lead(durationMs: Long): Long = min(LEAD_MS, durationMs / 10)

    /** Unknown ([C.TIME_UNSET]) or zero duration: never. */
    fun armed(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && durationMs != C.TIME_UNSET && durationMs - positionMs <= lead(durationMs)

    /** Seconds left until the end, rounded up (never negative). */
    fun secondsLeft(positionMs: Long, durationMs: Long): Int =
        if (durationMs <= 0) 0 else ((durationMs - positionMs + 999) / 1000).coerceAtLeast(0).toInt()
}

/**
 * Checks every 500 ms whether the file is in its last seconds ([PlayerUiState.updateNextUp]); it stops (and
 * resets) when there is no next episode ([enabled] false: movie, last episode).
 */
@Composable
internal fun NextUpTicker(player: Player, ui: PlayerUiState, enabled: Boolean) {
    LaunchedEffect(player, enabled) {
        if (!enabled) {
            ui.updateNextUp(0L, C.TIME_UNSET)
            return@LaunchedEffect
        }
        while (true) {
            ui.updateNextUp(player.currentPosition, player.duration)
            delay(TICK_MS)
        }
    }
}

/**
 * "Next episode" card at the bottom right with a countdown, visible with the controls hidden
 * ([PlayerUiState.nextUpShown]). OK starts the episode right away, Back removes the card and stops the
 * automatic switch (see [PlayerInput]); while paused the countdown stays still.
 */
@Composable
internal fun NextUpCard(ui: PlayerUiState, player: Player, modifier: Modifier = Modifier) {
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
        var seconds by remember { mutableIntStateOf(NextUpRules.secondsLeft(player.currentPosition, player.duration)) }
        LaunchedEffect(player) {
            while (true) {
                seconds = NextUpRules.secondsLeft(player.currentPosition, player.duration)
                delay(TICK_MS)
            }
        }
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
                Text(
                    stringResource(R.string.player_next_countdown, seconds),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"),
                    color = Light.copy(alpha = 0.8f),
                    maxLines = 1,
                )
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
