package it.homecinema.tv.ui.launch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.LaunchTileWidth
import it.homecinema.tv.ui.theme.LaunchWordmarkSize
import it.homecinema.tv.ui.theme.Light

private val TrackColor = Color(0xFFC4C4C7)
private val MarkWordmarkGap = 14.dp
private const val CLIP_FACTOR = 1.9f

/**
 * Black overlay with the Kinora lockup (mark + wordmark), drawn above the app. A lone focused tile, the
 * strip scrolls three positions under the fixed ring, then the wordmark appears. The mark mirrors `mark()`
 * in docs/icon/generate_icon.py. One clock ([elapsed]) is read only in draw and graphicsLayer lambdas, so
 * nothing recomposes per frame. Not skippable, decorative: no semantics, no focus.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun LaunchOverlay(onHomeReady: () -> Unit, onFinished: () -> Unit) {
    var elapsed by remember { mutableLongStateOf(0L) }
    var forcedAt by remember { mutableLongStateOf(-1L) }
    var wallNow by remember { mutableLongStateOf(0L) }
    var forcedWallAt by remember { mutableLongStateOf(0L) }
    val finished by rememberUpdatedState(onFinished)
    val homeReady by rememberUpdatedState(onHomeReady)

    // Back is already consumed by LaunchIntroGate; this covers predictive back on newer Android.
    BackHandler(enabled = true) {}
    DisposableEffect(Unit) { onDispose { LaunchIntroGate.finish() } }
    LaunchedEffect(Unit) {
        var last = -1L
        var wall = 0L
        var homeSignalled = false
        while (true) {
            androidx.compose.runtime.withFrameMillis { t ->
                if (last >= 0) {
                    val raw = t - last
                    wall = advanceWall(wall, raw)
                    wallNow = wall
                    elapsed = advance(elapsed, raw)
                }
                last = t
            }
            forcedExitAt(wall, elapsed, forcedAt.takeIf { it >= 0 })?.let {
                forcedAt = it
                forcedWallAt = wall
            }
            val done = isDone(elapsed, forcedAt.takeIf { it >= 0 }, wall, forcedWallAt)
            if (!homeSignalled && isHomeReady(elapsed, forcedAt.takeIf { it >= 0 }, done)) {
                homeSignalled = true
                homeReady()
            }
            if (done) break
        }
        finished()
    }

    fun frame() = frameAt(elapsed, forcedAt.takeIf { it >= 0 }, wallNow, forcedWallAt)

    val markWidth = LaunchTileWidth * CLIP_FACTOR
    val markHeight = LaunchTileWidth * 0.8f
    Box(
        Modifier
            .fillMaxSize()
            // Its own layer: the per-frame alpha does not invalidate the root layer shared with FilmApp.
            .graphicsLayer {
                alpha = frame().overlayAlpha
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .background(Color.Black)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.graphicsLayer {
                val f = frame()
                scaleX = f.lockupScale
                scaleY = f.lockupScale
                // The lone tile starts centred on screen; the whole lockup ends centred.
                translationX = f.lockupShift * (size.width - markWidth.toPx()) / 2f
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(
                Modifier
                    .size(markWidth, markHeight)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
            ) { drawMark(frame(), LaunchTileWidth.toPx()) }
            Spacer(Modifier.width(MarkWordmarkGap))
            Box(Modifier.graphicsLayer { alpha = frame().wordAlpha }) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontSize = with(LocalDensity.current) { LaunchWordmarkSize.toSp() },
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.5).sp,
                        color = Light,
                    ),
                )
            }
        }
    }
}

private fun DrawScope.drawMark(f: LaunchFrame, w: Float) {
    val h = w * 9f / 16f
    val corner = CornerRadius(w * 0.14f)
    val pitch = w * 1.12f
    val cx = size.width / 2f
    val cy = size.height / 2f
    val tileTop = cy - h / 2f

    clipRect(0f, 0f, size.width, size.height) {
        for (i in 0 until STRIP_SIZE) {
            val d = tileX(i, f.scroll)
            if (abs(d) > 1.5f) continue
            val a = if (i == 0) f.tileAlpha else f.neighbourAlpha
            if (a <= 0f) continue
            val left = cx + d * pitch - w / 2f
            val scale = if (i == 0) f.tileScale else 1f
            withTransform({ scale(scale, scale, Offset(left + w / 2f, cy)) }) {
                drawRoundRect(Light, Offset(left, tileTop), Size(w, h), corner, alpha = tileFill(d) * a)
                val bar = tileBar(d) * a
                if (bar > 0f) {
                    val pad = w * 0.09f
                    val bh = h * 0.07f
                    val barW = w - 2 * pad
                    val barTop = tileTop + h - pad - bh
                    val r = CornerRadius(bh / 2f)
                    drawRoundRect(TrackColor, Offset(left + pad, barTop), Size(barW, bh), r, alpha = bar)
                    drawRoundRect(Dark, Offset(left + pad, barTop), Size(barW * 0.38f, bh), r, alpha = bar)
                }
            }
        }
        // Fixed focus ring at the centre.
        if (f.ringAlpha > 0f) {
            val ring = w * 0.07f
            withTransform({ scale(f.ringScale, f.ringScale, Offset(cx, cy)) }) {
                drawRoundRect(
                    Light.copy(alpha = 0.75f),
                    Offset(cx - w / 2f - ring, tileTop - ring),
                    Size(w + 2 * ring, h + 2 * ring),
                    CornerRadius(w * 0.14f + ring),
                    style = Stroke(2.dp.toPx()),
                    alpha = f.ringAlpha,
                )
            }
        }
    }
    // One screen-space mask for everything (mark() in generate_icon.py): solid within 0.62w of the centre,
    // fading to 0 at 0.95w.
    val s = (0.95f * w - 0.62f * w) / size.width
    drawRect(
        brush = Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = 0f),
            s to Color.Black,
            1f - s to Color.Black,
            1f to Color.Black.copy(alpha = 0f),
            startX = 0f,
            endX = size.width,
        ),
        blendMode = BlendMode.DstIn,
    )
}
