@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import it.homecinema.tv.R
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Raised
import it.homecinema.tv.ui.theme.Scrim
import it.homecinema.tv.ui.theme.Track

private val WIDE_WIDTH = 208.dp
private val WIDE_HEIGHT = 117.dp

/**
 * 16:9 tile (208x117 dp, image decoded at 416x234 px) for Continue watching and episodes.
 * A size given by the caller's [modifier] takes precedence.
 * - [fraction] (0..1): 4 dp progress bar at the bottom ([Track] / [Light]); hidden when [watched].
 * - [watched]: round 22 dp check mark at the top right (it replaces the bar).
 * - [fallbackText] (e.g. "E5" or the title) in the center if the image is missing or fails to load;
 *   with [dimImage] the image (e.g. the show's backdrop in place of the still) is darkened and the text stays on top.
 * - [onLongClick]: long press (episode panel). [onFocused]: when focus is received.
 */
@Composable
fun WideCard(
    imageUrl: String?,
    fallbackText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fraction: Float? = null,
    watched: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onFocused: (() -> Unit)? = null,
    dimImage: Boolean = false,
) {
    val shape = RoundedCornerShape(10.dp)
    val context = LocalPlatformContext.current
    val density = LocalDensity.current
    val wPx = with(density) { WIDE_WIDTH.roundToPx() }
    val hPx = with(density) { WIDE_HEIGHT.roundToPx() }
    var failed by remember(imageUrl) { mutableStateOf(false) }
    Card(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier
            .then(if (onFocused != null) Modifier.onFocusChanged { if (it.isFocused) onFocused() } else Modifier)
            .width(WIDE_WIDTH)
            .height(WIDE_HEIGHT),
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(containerColor = Raised, focusedContainerColor = Raised),
        scale = CardDefaults.scale(focusedScale = FOCUSED_CARD_SCALE),
        border = CardDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, Light), shape = shape),
        ),
        glow = CardDefaults.glow(),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (imageUrl != null && !failed) {
                val request = remember(imageUrl, wPx, hPx) {
                    ImageRequest.Builder(context)
                        .data(imageUrl)
                        .size(wPx, hPx)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onError = { failed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val showText = imageUrl == null || failed || dimImage
            if (dimImage && imageUrl != null && !failed) {
                Box(Modifier.fillMaxSize().background(Scrim.copy(alpha = 0.55f)))
            }
            if (showText) {
                Text(
                    fallbackText,
                    style = MaterialTheme.typography.titleMedium,
                    color = Light,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 12.dp),
                )
            }
            if (watched) {
                CornerIconChip(
                    icon = R.drawable.ic_check_circle_fill,
                    iconSize = 22.dp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                )
            }
            val shown = tileBarFraction(watched, fraction)
            if (shown != null) {
                ProgressBar(
                    fraction = shown,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/**
 * 22 dp round chip ([Scrim] at 60%) with [icon] tinted [Light] at the center, [iconSize] wide.
 * The caller positions it, e.g. `.align(Alignment.TopEnd).padding(6.dp)`.
 */
@Composable
internal fun CornerIconChip(@DrawableRes icon: Int, iconSize: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(22.dp)
            .background(Scrim.copy(alpha = 0.6f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = Light,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Fraction shown by a tile's bar: none for a watched item (the check mark says it), else the progress. */
internal fun tileBarFraction(watched: Boolean, fraction: Float?): Float? = if (watched) null else fraction

/** 4 dp progress bar: [Track] rail, watched part in [Light]. */
@Composable
internal fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape)
            .background(Track),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(4.dp)
                .background(Light),
        )
    }
}
