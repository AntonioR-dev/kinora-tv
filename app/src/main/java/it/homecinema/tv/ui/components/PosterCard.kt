@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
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
import coil3.request.crossfade
import it.homecinema.tv.R
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Raised
import it.homecinema.tv.ui.theme.Scrim

/** Scale of focused cards (§1). */
internal const val FOCUSED_CARD_SCALE = 1.08f
private const val POSTER_CROSSFADE_MS = 150

/**
 * Poster with 1.08 magnification and a 2 dp light border when focused with the remote.
 * With [imageUrl] it shows the poster, decoded at the card's pixel size
 * (106x159 dp → 212x318 px, 112x168 dp → 224x336 px at 320 dpi, §4); without an image, while
 * loading or on error, the title stays centered.
 * [badgeCount]: collection badge at the bottom right (stack icon + number). [onFocused]: called
 * when the card receives focus. [favorite]: bookmark chip at the top right. [modifier] goes on the node that takes focus.
 */
@Composable
fun PosterCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    imageUrl: String? = null,
    width: Dp = 140.dp,
    height: Dp = 210.dp,
    badgeCount: Int? = null,
    onFocused: (() -> Unit)? = null,
    favorite: Boolean = false,
) {
    val shape = RoundedCornerShape(8.dp)
    val context = LocalPlatformContext.current
    val density = LocalDensity.current
    val wPx = with(density) { width.roundToPx() }
    val hPx = with(density) { height.roundToPx() }
    Card(
        onClick = onClick,
        modifier = modifier
            .then(if (onFocused != null) Modifier.onFocusChanged { if (it.isFocused) onFocused() } else Modifier)
            .width(width)
            .height(height),
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(containerColor = Raised, focusedContainerColor = Raised),
        scale = CardDefaults.scale(focusedScale = FOCUSED_CARD_SCALE),
        border = CardDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, Light), shape = shape),
        ),
        glow = CardDefaults.glow(),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // The title sits under the image: the opaque poster covers it as soon as it loads.
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = Light,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            if (imageUrl != null) {
                val request = remember(imageUrl, wPx, hPx) {
                    ImageRequest.Builder(context)
                        .data(imageUrl)
                        .size(wPx, hPx)
                        .crossfade(POSTER_CROSSFADE_MS)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (badgeCount != null) {
                CountBadge(
                    count = badgeCount,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp),
                )
            }
            if (favorite) {
                CornerIconChip(
                    icon = R.drawable.ic_bookmark_fill,
                    iconSize = 14.dp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                )
            }
        }
    }
}

/** Collection badge (§1.2): 22 dp tall pill, 70% black, 14 dp stack icon + number in `labelMedium`. */
@Composable
internal fun CountBadge(count: Int, modifier: Modifier = Modifier) {
    Row(
        modifier
            .height(22.dp)
            .background(Scrim.copy(alpha = 0.7f), CircleShape)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_stack),
            contentDescription = null,
            tint = Light,
            modifier = Modifier.size(14.dp),
        )
        Text(count.toString(), style = MaterialTheme.typography.labelMedium, color = Light)
    }
}
