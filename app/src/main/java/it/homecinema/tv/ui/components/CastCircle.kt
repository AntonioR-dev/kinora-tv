@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import it.homecinema.tv.R
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Raised

private val CAST_CIRCLE = 96.dp
private val CAST_WIDTH = 120.dp

/**
 * Cast member: 96 dp circle with a `w185` photo (decoded at 192x192 px), below it the name in `titleSmall`
 * and the character in gray `bodySmall`, one line each, 120 dp wide. The circle takes focus
 * (scale 1.08 and light border like the cards) but OK does nothing. Without a photo: person icon on [Raised].
 * [modifier] goes on the circle (the node that takes focus).
 */
@Composable
fun CastCircle(
    name: String,
    character: String?,
    photoUrl: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalPlatformContext.current
    val px = with(LocalDensity.current) { CAST_CIRCLE.roundToPx() }
    Column(Modifier.width(CAST_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = {},
            modifier = modifier.size(CAST_CIRCLE),
            shape = ClickableSurfaceDefaults.shape(shape = CircleShape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Raised,
                contentColor = Light,
                focusedContainerColor = Raised,
                focusedContentColor = Light,
                pressedContainerColor = Raised,
                pressedContentColor = Light,
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = FOCUSED_CARD_SCALE),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(BorderStroke(2.dp, Light), shape = CircleShape),
            ),
            glow = ClickableSurfaceDefaults.glow(),
        ) {
            Box(Modifier.fillMaxSize().clip(CircleShape), contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_person),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp),
                )
                if (photoUrl != null) {
                    val request = remember(photoUrl, px) {
                        ImageRequest.Builder(context)
                            .data(photoUrl)
                            .size(px, px)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            name,
            style = MaterialTheme.typography.titleSmall,
            color = Light,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!character.isNullOrBlank()) {
            Text(
                character,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
