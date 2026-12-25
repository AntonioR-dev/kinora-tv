@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.ui.theme.ActionHeight
import it.homecinema.tv.ui.theme.ActionIconSize
import it.homecinema.tv.ui.theme.ActionPaddingH
import it.homecinema.tv.ui.theme.BarGlass
import it.homecinema.tv.ui.theme.ChromeHeight
import it.homecinema.tv.ui.theme.ChromeIconSize
import it.homecinema.tv.ui.theme.ChromeTabPadding
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Glass
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light

/** Scale of buttons, tabs and items when focused (§1). */
internal const val FOCUSED_BUTTON_SCALE = 1.05f

/**
 * Pill button [ActionHeight] (40 dp) tall, [ActionPaddingH] (22 dp) horizontal padding.
 * [primary]: light ([Light]) with dark text; at rest it is slightly transparent, when focused
 * it becomes solid, scales up and gets a light outer border (it stays recognizable even though it is
 * already light). Non-primary: from [Glass] to [Light] with [Dark] text.
 * [supporting] (e.g. "42 min left") follows the text, in a lighter weight.
 */
@Composable
fun PillButton(
    text: String,
    @DrawableRes icon: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    supporting: String? = null,
    enabled: Boolean = true,
    /** Non-primary only: text color (e.g. a destructive action), with a [GlassStroke] outline at rest. */
    accent: Color? = null,
) {
    val colors = if (primary) {
        ButtonDefaults.colors(
            containerColor = Light.copy(alpha = 0.82f),
            contentColor = Dark,
            focusedContainerColor = Light,
            focusedContentColor = Dark,
            pressedContainerColor = Light,
            pressedContentColor = Dark,
            disabledContainerColor = Glass,
            disabledContentColor = Light.copy(alpha = 0.5f),
        )
    } else {
        ButtonDefaults.colors(
            containerColor = Glass,
            contentColor = accent ?: Light,
            focusedContainerColor = Light,
            focusedContentColor = accent ?: Dark,
            pressedContainerColor = Light,
            pressedContentColor = accent ?: Dark,
            disabledContainerColor = Glass,
            disabledContentColor = Light.copy(alpha = 0.5f),
        )
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = ActionHeight),
        scale = ButtonDefaults.scale(focusedScale = FOCUSED_BUTTON_SCALE),
        glow = ButtonDefaults.glow(),
        shape = ButtonDefaults.shape(shape = CircleShape),
        colors = colors,
        border = if (primary) {
            ButtonDefaults.border(
                border = Border.None,
                focusedBorder = Border(BorderStroke(2.dp, Light), inset = (-4).dp, shape = CircleShape),
                // A disabled button can still hold focus: keep it visible.
                focusedDisabledBorder = Border(BorderStroke(2.dp, Light), inset = (-4).dp, shape = CircleShape),
            )
        } else {
            ButtonDefaults.border(
                border = if (accent == null) {
                    Border.None
                } else {
                    Border(BorderStroke(GlassStrokeWidth, GlassStroke), shape = CircleShape)
                },
                focusedBorder = Border.None,
                // A disabled button can still hold focus: keep it visible.
                focusedDisabledBorder = Border(BorderStroke(2.dp, Light), inset = (-4).dp, shape = CircleShape),
            )
        },
        contentPadding = PaddingValues(horizontal = ActionPaddingH, vertical = 8.dp),
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ActionIconSize))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        if (supporting != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                supporting,
                style = MaterialTheme.typography.bodyMedium,
                color = LocalContentColor.current.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Pill button of the chrome family: [ChromeHeight] (36 dp) tall like the tab bar and the view toggle.
 * At rest [BarGlass] with a [GlassStroke] outline; focused: [Light] with [Dark] text, scale 1.05.
 * 18 dp [icon] (optional), `labelLarge` text, [ChromeTabPadding] horizontal padding.
 */
@Composable
fun ChromePillButton(
    text: String,
    @DrawableRes icon: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(ChromeHeight),
        scale = ButtonDefaults.scale(focusedScale = FOCUSED_BUTTON_SCALE),
        glow = ButtonDefaults.glow(),
        shape = ButtonDefaults.shape(shape = CircleShape),
        colors = ButtonDefaults.colors(
            containerColor = BarGlass,
            contentColor = Light,
            focusedContainerColor = Light,
            focusedContentColor = Dark,
            pressedContainerColor = Light,
            pressedContentColor = Dark,
        ),
        border = ButtonDefaults.border(
            border = Border(BorderStroke(GlassStrokeWidth, GlassStroke), shape = CircleShape),
            focusedBorder = Border.None,
        ),
        contentPadding = PaddingValues(horizontal = ChromeTabPadding, vertical = 0.dp),
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ChromeIconSize))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/**
 * Round icon-only button (favorite, watched, "…", menu): from [Glass] to [Light] when focused,
 * icon from [Light] to [Dark], scale 1.05. The icon is half the diameter (20 dp at the default [ActionHeight], 18 dp at 36 dp). While focused it shows its
 * [contentDescription] as a label at [labelPlacement] (null: none), see [focusLabel].
 */
@Composable
fun RoundIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = ActionHeight,
    labelPlacement: LabelPlacement? = LabelPlacement.Below,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(size)
            // Before the button's own focusable (inside IconButton): it sees its focus.
            .then(if (labelPlacement != null) Modifier.focusLabel(contentDescription, labelPlacement) else Modifier),
        scale = IconButtonDefaults.scale(focusedScale = FOCUSED_BUTTON_SCALE),
        glow = IconButtonDefaults.glow(),
        shape = IconButtonDefaults.shape(shape = CircleShape),
        colors = IconButtonDefaults.colors(
            containerColor = Glass,
            contentColor = Light,
            focusedContainerColor = Light,
            focusedContentColor = Dark,
            pressedContainerColor = Light,
            pressedContentColor = Dark,
        ),
        border = IconButtonDefaults.border(border = Border.None, focusedBorder = Border.None),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = contentDescription,
            modifier = Modifier.size(size / 2),
        )
    }
}
