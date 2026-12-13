@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.CatalogView
import it.homecinema.tv.ui.theme.BarGlass
import it.homecinema.tv.ui.theme.ChromeInnerHeight
import it.homecinema.tv.ui.theme.ChromeInnerIconSize
import it.homecinema.tv.ui.theme.ChromeInset
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.SelectedFaint

/**
 * View toggle: 96x36 dp pill (3 bubbles of 30 dp in a [ChromeInset] 3 dp frame) with three icons (list, grid, tiles); the active one
 * sits on a circle. It is A SINGLE focusable element ([modifier] goes there, for
 * `focusRequester`/`focusProperties`): OK switches to the next view by calling [onViewChange]
 * with `view.next()` (List → Grid → Tiles → List).
 * Without focus: [BarGlass] background with a [GlassStroke] border, active circle light at 22%. When focused: [Light] background, [Dark] icons,
 * dark active circle with a light icon; scale 1.05.
 */
@Composable
fun ViewToggle(
    view: CatalogView,
    onViewChange: (CatalogView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val description = stringResource(
        when (view) {
            CatalogView.LIST -> R.string.cmp_view_list_active
            CatalogView.GRID -> R.string.cmp_view_grid_active
            CatalogView.WIDE -> R.string.cmp_view_wide_active
        },
    )
    Surface(
        onClick = { onViewChange(view.next()) },
        modifier = modifier
            .focusLabel(stringResource(R.string.cmp_view_label))
            .semantics { contentDescription = description },
        shape = ClickableSurfaceDefaults.shape(shape = CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = BarGlass,
            contentColor = Light,
            focusedContainerColor = Light,
            focusedContentColor = Dark,
            pressedContainerColor = Light,
            pressedContentColor = Dark,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = FOCUSED_BUTTON_SCALE),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(GlassStrokeWidth, GlassStroke)),
            focusedBorder = Border.None,
        ),
        glow = ClickableSurfaceDefaults.glow(),
        interactionSource = interaction,
    ) {
        Row(Modifier.padding(ChromeInset), verticalAlignment = Alignment.CenterVertically) {
            ToggleIcon(R.drawable.ic_list, active = view == CatalogView.LIST, focused = focused)
            ToggleIcon(R.drawable.ic_grid, active = view == CatalogView.GRID, focused = focused)
            ToggleIcon(R.drawable.ic_view_wide, active = view == CatalogView.WIDE, focused = focused)
        }
    }
}

@Composable
private fun ToggleIcon(@DrawableRes icon: Int, active: Boolean, focused: Boolean) {
    val content = if (focused) Dark else Light
    val bubble = when {
        !active -> Color.Transparent
        focused -> Dark
        else -> SelectedFaint
    }
    val tint = when {
        active -> Light
        else -> content.copy(alpha = 0.6f)
    }
    Box(
        Modifier
            .size(ChromeInnerHeight)
            .background(bubble, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(ChromeInnerIconSize))
    }
}
