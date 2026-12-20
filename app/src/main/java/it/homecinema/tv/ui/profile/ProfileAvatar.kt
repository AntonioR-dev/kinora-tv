@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.Canvas as GraphicsCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Glow
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.profile.ProfileRules
import it.homecinema.tv.ui.theme.BarGlass
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light

private val CurrentGreen = Color(0xFF30D158)

/** Vertical gradient of a palette color. */
internal fun avatarBrush(color: String): Brush = AvatarCatalog.colors(color).let {
    Brush.verticalGradient(listOf(rgb(it.top), rgb(it.bottom)))
}

/** A profile's circle: its glyph or, without an avatar, the initial of the name, on its color. */
@Composable
fun ProfileAvatar(avatar: String?, name: String, color: String, size: Dp, modifier: Modifier = Modifier) {
    val initial = ProfileRules.initial(name)
    Box(
        modifier.size(size).background(avatarBrush(color), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            avatar != null && avatar in AvatarCatalog.IDS -> Glyph(avatar, color)
            initial.isEmpty() -> PersonIcon(size)
            else -> {
                // Sized from the circle, so the system font scale is ignored.
                val fontSize = with(LocalDensity.current) { (size * 0.45f).toSp() }
                Text(
                    initial,
                    style = TextStyle(
                        fontFamily = MaterialTheme.typography.titleLarge.fontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = fontSize,
                    ),
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun GuestAvatar(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).background(avatarBrush(AvatarCatalog.GUEST_COLOR), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        PersonIcon(size)
    }
}

/** The avatar of whoever is using the app. [profile] is the up to date registry entry of an [Active.User]. */
@Composable
fun ActiveAvatar(profile: Profile?, size: Dp, modifier: Modifier = Modifier) {
    if (profile == null) {
        GuestAvatar(size, modifier)
    } else {
        ProfileAvatar(profile.avatar, profile.name, profile.color, size, modifier)
    }
}

/** An avatar as the leading element of a menu row: keeps the mockup's gap before the label. */
@Composable
fun RowAvatar(content: @Composable () -> Unit) {
    Box(Modifier.padding(end = 6.dp)) { content() }
}

/** Green check with a dark ring, on the profile in use. */
@Composable
fun CurrentBadge(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val d = this.size.width
        drawCircle(Dark)
        drawCircle(CurrentGreen, radius = d / 2 - 2.dp.toPx())
        val stroke = d * 0.1f
        drawLine(Color.White, Offset(d * 0.3f, d * 0.52f), Offset(d * 0.44f, d * 0.65f), stroke, StrokeCap.Round)
        drawLine(Color.White, Offset(d * 0.44f, d * 0.65f), Offset(d * 0.71f, d * 0.37f), stroke, StrokeCap.Round)
    }
}

/** The translucent "+" circle of "Add Profile". */
@Composable
fun AddAvatar(size: Dp, modifier: Modifier = Modifier) {
    Canvas(
        modifier
            .size(size)
            .background(BarGlass, CircleShape)
            .background(Color.White.copy(alpha = 0.08f), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
    ) {
        val arm = this.size.width * 0.17f
        val width = maxOf(1.5.dp.toPx(), this.size.width * 0.032f)
        drawLine(Light, Offset(center.x - arm, center.y), Offset(center.x + arm, center.y), width, androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(Light, Offset(center.x, center.y - arm), Offset(center.x, center.y + arm), width, androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

@Composable
private fun PersonIcon(size: Dp) {
    Icon(
        painterResource(R.drawable.ic_person),
        contentDescription = null,
        tint = Color.White.copy(alpha = 0.95f),
        modifier = Modifier.size(size / 2),
    )
}

/** The glyph with its soft shadow. The shadow is blurred once in software, then reused. */
@Composable
private fun Glyph(id: String, color: String) {
    val colors = AvatarCatalog.colors(color)
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val px = this.size.width.toInt().coerceAtLeast(1)
            val bitmap = ImageBitmap(px, px)
            CanvasDrawScope().draw(this, layoutDirection, GraphicsCanvas(bitmap), this.size) {
                drawAvatarGlyph(id, colors)
            }
            val unit = px / 100f
            val (alpha, offset) = glyphShadow(bitmap.asAndroidBitmap(), blurPx = 2.5f * unit)
            val shadow = alpha.asImageBitmap()
            onDrawBehind {
                drawImage(
                    shadow,
                    topLeft = offset + Offset(0f, 1.8f * unit),
                    alpha = 0.22f,
                    colorFilter = ColorFilter.tint(Color.Black),
                )
                drawAvatarGlyph(id, colors)
            }
        },
    )
}

/**
 * Focusable circle: on focus it scales to [focusedScale] with a 3 dp light ring and a soft shadow.
 * [content] draws the circle.
 */
@Composable
fun FocusableCircle(
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusedScale: Float = 1.1f,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(size),
        shape = ClickableSurfaceDefaults.shape(shape = CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Light,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = Light,
            pressedContainerColor = Color.Transparent,
            pressedContentColor = Light,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(3.dp, Light), inset = (-1.5).dp, shape = CircleShape),
        ),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(Color.Black.copy(alpha = 0.6f), 14.dp)),
    ) {
        content()
    }
}
