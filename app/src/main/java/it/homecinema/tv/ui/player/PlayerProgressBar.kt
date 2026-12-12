package it.homecinema.tv.ui.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.theme.Buffered
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Track
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How often the position is redrawn (only with the controls visible: this composable exists only then). */
private const val TICK_MS = 500L

/** Height of the bar area: it holds the target marker (20 dp), centered on the track. */
private val BAR_AREA = 20.dp

/** Height of the times row. */
private val TIME_ROW = 20.dp

/** Total height of [PlayerProgressBar]: bar, 2 dp, times row. */
internal val PROGRESS_BLOCK_HEIGHT = BAR_AREA + 2.dp + TIME_ROW

/**
 * Progress bar with the times (docs/UI_DESIGN.md §A4). The position is read only in the draw phase
 * and in the two time texts, on every tick of a 500 ms counter: the rest of the controls
 * does not recompose while the video plays.
 */
@Composable
internal fun PlayerProgressBar(player: Player, ui: PlayerUiState, modifier: Modifier = Modifier) {
    val tick = remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(TICK_MS)
            tick.intValue++
        }
    }
    val barFocused = ui.focus == PlayerFocus.Bar
    // Read only in the draw phase: the animation does not recompose.
    val trackHeight = animateDpAsState(if (barFocused) 8.dp else 4.dp, tween(150), label = "barHeight")
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(BAR_AREA)) {
            tick.intValue
            drawBar(
                durationMs = player.duration,
                positionMs = player.currentPosition,
                bufferedMs = player.bufferedPosition,
                targetMs = ui.scrubTargetMs,
                trackHeight = trackHeight.value.toPx(),
                showPlayhead = barFocused,
            )
        }
        Spacer(Modifier.height(2.dp))
        Box(Modifier.fillMaxWidth().height(TIME_ROW)) {
            ElapsedTime(player, ui, tick)
            RemainingTime(player, ui, tick, Modifier.align(Alignment.CenterEnd))
        }
    }
}

private fun DrawScope.drawBar(
    durationMs: Long,
    positionMs: Long,
    bufferedMs: Long,
    targetMs: Long?,
    trackHeight: Float,
    showPlayhead: Boolean,
) {
    val width = size.width
    val top = (size.height - trackHeight) / 2
    fun x(ms: Long): Float = if (durationMs > 0) ms.coerceIn(0L, durationMs).toFloat() / durationMs * width else 0f

    val track = Path().apply {
        addRoundRect(RoundRect(0f, top, width, top + trackHeight, CornerRadius(trackHeight / 2)))
    }
    clipPath(track) {
        drawRect(Track, Offset(0f, top), Size(width, trackHeight))
        drawRect(Buffered, Offset(0f, top), Size(x(bufferedMs), trackHeight))
        if (targetMs == null) {
            drawRect(Light, Offset(0f, top), Size(x(positionMs), trackHeight))
        } else {
            // During a seek: solid up to the nearer of the two points, then the stretch up to the target at 55%.
            val from = x(min(positionMs, targetMs))
            val to = x(max(positionMs, targetMs))
            drawRect(Light, Offset(0f, top), Size(from, trackHeight))
            drawRect(Light.copy(alpha = 0.55f), Offset(from, top), Size(to - from, trackHeight))
        }
    }
    val markerWidth = 4.dp.toPx()
    when {
        targetMs != null -> marker(x(targetMs), markerWidth, 20.dp.toPx())
        showPlayhead -> marker(x(positionMs), markerWidth, 16.dp.toPx())
    }
}

private fun DrawScope.marker(centerX: Float, w: Float, h: Float) {
    val left = (centerX - w / 2).coerceIn(0f, size.width - w)
    drawRoundRect(Light, Offset(left, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
}

@Composable
private fun timeStyle(): TextStyle =
    MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontFeatureSettings = "tnum")

/** Elapsed time (or the target point during a seek), centered under the position and kept inside the bar. */
@Composable
private fun ElapsedTime(player: Player, ui: PlayerUiState, tick: MutableIntState) {
    tick.intValue
    val durationMs = player.duration
    val positionMs = ui.scrubTargetMs ?: player.currentPosition
    val paused = !ui.playWhenReady
    val style = timeStyle()
    Layout(
        content = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(PlayerTime.format(positionMs), style = style, color = Light)
                if (paused) {
                    Spacer(Modifier.width(6.dp))
                    Image(
                        painterResource(R.drawable.ic_pause),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(Light),
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = constraints.maxWidth
        val fraction = if (durationMs > 0) positionMs.coerceIn(0L, durationMs).toFloat() / durationMs else 0f
        val x = (fraction * width - placeable.width / 2f).roundToInt().coerceIn(0, max(0, width - placeable.width))
        val height = max(placeable.height, constraints.minHeight)
        layout(width, height) { placeable.place(x, (height - placeable.height) / 2) }
    }
}

/** Remaining time, on the right ("−1:05:49"); nothing if the duration is unknown. */
@Composable
private fun RemainingTime(player: Player, ui: PlayerUiState, tick: MutableIntState, modifier: Modifier) {
    tick.intValue
    val text = PlayerTime.remaining(ui.scrubTargetMs ?: player.currentPosition, player.duration) ?: return
    Text(text, style = timeStyle(), color = Light.copy(alpha = 0.8f), modifier = modifier)
}
