package it.homecinema.tv.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Scrim

/**
 * Scrims over the sharp backdrop.
 * - [Detail] (§1): horizontal black 0.85 on the left → transparent at 65% of the width;
 *   vertical transparent up to 45% of the height → solid black at the bottom.
 * - [Home]: lighter at the top (the image shows behind the logo), darker from 55% down, where
 *   the rows sit: horizontal 0.75 → 0 at 60%; vertical 0 up to 35% → 0.92 at 62% → 1.0.
 * - [Dim]: uniform black 0.7 scrim (page B of the detail pages, under the panels).
 */
enum class ScrimStyle { Home, Detail, Dim }

private const val HOME_FADE_MS = 800
private const val SOFT_FADE_MS = 300

/**
 * Full-screen backdrop: `w1280` image decoded at 1280x720 (Crop) with gradient scrims.
 * The new image is downloaded first and replaces the old one only once loaded successfully,
 * with a [fadeMs] crossfade (the first backdrop appears without a crossfade). Without [url] or on
 * error the [Dark] background with the scrims remains.
 */
@Composable
fun BackdropLayer(
    url: String?,
    modifier: Modifier = Modifier,
    scrim: ScrimStyle = ScrimStyle.Detail,
    fadeMs: Int = HOME_FADE_MS,
) {
    Box(modifier.fillMaxSize().background(Dark)) {
        PreloadedImage(
            url = url,
            fadeMs = fadeMs,
            request = ComponentImages::backdrop,
            filterQuality = FilterQuality.Low,
        )
        Box(Modifier.fillMaxSize().scrim(scrim))
    }
}

/**
 * Soft backdrop for the list and for detail pages without a sharp backdrop: `w300` scaled down to 160x90, blurred
 * only once ([SmallBlurTransformation]), scaled up with [FilterQuality.Low] and veiled with black 0.55.
 */
@Composable
fun SoftBackdrop(
    url: String?,
    modifier: Modifier = Modifier,
    fadeMs: Int = SOFT_FADE_MS,
) {
    Box(modifier.fillMaxSize().background(Dark)) {
        PreloadedImage(
            url = url,
            fadeMs = fadeMs,
            request = ComponentImages::softBackdrop,
            filterQuality = FilterQuality.Low,
        )
        Box(Modifier.fillMaxSize().background(Scrim.copy(alpha = 0.55f)))
    }
}

@Immutable
private class Shown(val url: String, val bitmap: ImageBitmap)

/** Preloads with the ImageLoader and shows only on success; two crossfading layers (alpha on graphicsLayer). */
@Composable
private fun PreloadedImage(
    url: String?,
    fadeMs: Int,
    request: (PlatformContext, String) -> ImageRequest,
    filterQuality: FilterQuality,
) {
    val context = LocalPlatformContext.current
    var shown by remember { mutableStateOf<Shown?>(null) }
    var hadImage by remember { mutableStateOf(false) }

    LaunchedEffect(url) {
        if (url == null) {
            shown = null
            return@LaunchedEffect
        }
        if (shown?.url == url) return@LaunchedEffect
        val result = SingletonImageLoader.get(context).execute(request(context, url))
        // On error the previous image is kept: better than an empty background.
        if (result is SuccessResult) shown = Shown(url, result.image.toBitmap().asImageBitmap())
    }

    // First image without a crossfade; later ones with [fadeMs].
    val spec = tween<Float>(durationMillis = if (hadImage) fadeMs else 0)
    Crossfade(targetState = shown, animationSpec = spec, label = "backdrop") { s ->
        if (s != null) {
            Image(
                bitmap = s.bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = filterQuality,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    SideEffect { if (shown != null && !hadImage) hadImage = true }
}

private fun Modifier.scrim(style: ScrimStyle): Modifier = drawWithCache {
    when (style) {
        ScrimStyle.Dim -> onDrawBehind { drawRect(Scrim.copy(alpha = 0.7f)) }
        ScrimStyle.Detail -> {
            val h = Brush.horizontalGradient(
                0f to Scrim.copy(alpha = 0.85f),
                0.65f to Color.Transparent,
                endX = size.width,
            )
            val v = Brush.verticalGradient(
                0f to Color.Transparent,
                0.45f to Color.Transparent,
                1f to Scrim,
                endY = size.height,
            )
            onDrawBehind {
                drawRect(h)
                drawRect(v)
            }
        }
        ScrimStyle.Home -> {
            val h = Brush.horizontalGradient(
                0f to Scrim.copy(alpha = 0.75f),
                0.6f to Color.Transparent,
                endX = size.width,
            )
            val v = Brush.verticalGradient(
                0f to Color.Transparent,
                0.35f to Color.Transparent,
                0.62f to Scrim.copy(alpha = 0.92f),
                1f to Scrim,
                endY = size.height,
            )
            onDrawBehind {
                drawRect(h)
                drawRect(v)
            }
        }
    }
}
