@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.WideArt
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Raised
import it.homecinema.tv.ui.theme.Scrim

/** Tile of the tiles view: 198x111 dp, image at 396x222 px (§A.1). */
internal val WIDE_ART_WIDTH = 198.dp
internal val WIDE_ART_HEIGHT = 111.dp

/** Logo at most 60% x 38% of the tile. */
private val TILE_LOGO_WIDTH = 119.dp
private val TILE_LOGO_HEIGHT = 42.dp

/**
 * Crop of the 2:3 poster into the 16:9 tile: the top 37% remains. The poster is the textless one
 * from TMDb when available (the title is drawn on top); otherwise the localized poster, whose printed
 * title (usually in the middle or at the bottom) mostly ends up outside the crop.
 */
private val POSTER_CROP_ALIGNMENT = Alignment.TopCenter

/** Space taken from the title when the collection badge sits at the bottom right. */
private val BADGE_RESERVE = 48.dp

/**
 * Bottom scrim: transparent up to 40% of the height, black at 55% at the bottom. Without explicit bounds
 * the gradient spans the height of the drawn area, so a single object serves all tiles.
 */
private val TILE_SCRIM = Brush.verticalGradient(
    0.4f to Color.Transparent,
    1f to Scrim.copy(alpha = 0.55f),
)

/**
 * Darker scrim for cropped posters: the title lies entirely over the image and many posters
 * are light (e.g. white background), so more contrast is needed than on backdrops without text.
 */
private val POSTER_SCRIM = Brush.verticalGradient(
    0.2f to Color.Transparent,
    1f to Scrim.copy(alpha = 0.85f),
)

/**
 * 16:9 tile of the tiles view and of the wide Home rows (§A.3); [art] decides the content:
 * - [WideArt.Backdrop]: cropped backdrop without text, bottom scrim and small logo at the bottom
 *   left; if the logo fails to load, [title] appears as text;
 * - [WideArt.Poster]: poster cropped at the top ([POSTER_CROP_ALIGNMENT]), scrim and [title] at the bottom left;
 * - [WideArt.Text]: only [title] on a `Raised` background.
 * [badgeCount] (collections) draws the badge at the bottom right; [favorite] a bookmark chip at the top right. No title below the tile.
 * When focused: scale 1.08 and a 2 dp light border. [modifier] goes on the node that takes focus
 * (for `focusRequester`/`focusProperties`).
 */
@Composable
fun WideArtCard(
    title: String,
    art: WideArt,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    badgeCount: Int? = null,
    favorite: Boolean = false,
) {
    val shape = RoundedCornerShape(10.dp)
    val context = LocalPlatformContext.current
    Card(
        onClick = onClick,
        modifier = modifier
            .then(if (onFocused != null) Modifier.onFocusChanged { if (it.isFocused) onFocused() } else Modifier)
            .width(WIDE_ART_WIDTH)
            .height(WIDE_ART_HEIGHT),
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(containerColor = Raised, focusedContainerColor = Raised),
        scale = CardDefaults.scale(focusedScale = FOCUSED_CARD_SCALE),
        border = CardDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, Light), shape = shape),
        ),
        glow = CardDefaults.glow(),
    ) {
        Box(Modifier.fillMaxSize()) {
            when (art) {
                is WideArt.Backdrop -> BackdropArt(title, art)
                is WideArt.Poster -> {
                    val request = remember(art.posterUrl) { ComponentImages.posterCrop(context, art.posterUrl) }
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = POSTER_CROP_ALIGNMENT,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Sibling after the image: a drawBehind on the container would end up under the image.
                    Box(Modifier.matchParentSize().drawBehind { drawRect(POSTER_SCRIM) })
                    TileTitle(title, reserveBadge = badgeCount != null, modifier = Modifier.align(Alignment.BottomStart))
                }
                WideArt.Text ->
                    TileTitle(title, reserveBadge = badgeCount != null, modifier = Modifier.align(Alignment.BottomStart))
            }
            if (badgeCount != null) {
                CountBadge(badgeCount, Modifier.align(Alignment.BottomEnd).padding(6.dp))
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

/** Backdrop without text, scrim and small logo; if the logo fails to load, the title as text. */
@Composable
private fun BoxScope.BackdropArt(title: String, art: WideArt.Backdrop) {
    val context = LocalPlatformContext.current
    var logoFailed by remember(art) { mutableStateOf(false) }
    val background = remember(art.imageUrl) { ComponentImages.wideArt(context, art.imageUrl) }
    AsyncImage(
        model = background,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
    )
    // Sibling after the image: a drawBehind on the container would end up under the image.
    Box(Modifier.matchParentSize().drawBehind { drawRect(TILE_SCRIM) })
    if (logoFailed) {
        TileTitle(title, reserveBadge = false, modifier = Modifier.align(Alignment.BottomStart))
    } else {
        val logo = remember(art.logoUrl) { ComponentImages.logoSmall(context, art.logoUrl) }
        AsyncImage(
            model = logo,
            contentDescription = title,
            contentScale = ContentScale.Fit,
            alignment = Alignment.BottomStart,
            onError = { logoFailed = true },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(10.dp)
                .size(TILE_LOGO_WIDTH, TILE_LOGO_HEIGHT),
        )
    }
}

/** Title at the bottom left (2 lines at most); [reserveBadge] leaves room for the collection badge. */
@Composable
private fun TileTitle(title: String, reserveBadge: Boolean, modifier: Modifier = Modifier) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = Light,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .padding(10.dp)
            .widthIn(max = WIDE_ART_WIDTH - 20.dp - if (reserveBadge) BADGE_RESERVE else 0.dp),
    )
}
