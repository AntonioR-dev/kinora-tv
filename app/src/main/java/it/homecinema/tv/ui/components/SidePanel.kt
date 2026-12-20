package it.homecinema.tv.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Scrim

private const val PANEL_SLIDE_MS = 200

/**
 * Side panel over the screen (Home menu on the left, "…" of the detail pages on the right).
 * It slides in over 200 ms (only `graphicsLayer`: panel translation and scrim alpha).
 * When open: focus enters the panel (first element, or [initialFocus] inside [content]) and cannot leave it with the arrow keys; Back
 * calls [onDismiss]. Giving focus back to the element that opened it is up to the caller, after
 * setting [visible] to false. It must be placed as the last child of a full-screen Box.
 */
@Composable
fun SidePanel(
    visible: Boolean,
    fromStart: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 360.dp,
    initialFocus: FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(PANEL_SLIDE_MS),
        label = "sidePanel",
    )
    val isVisible by rememberUpdatedState(visible)
    val focus = remember { FocusRequester() }
    BackHandler(enabled = visible) { onDismiss() }
    InitialFocus(initialFocus ?: focus, key = visible, enabled = visible)
    if (!visible && progress == 0f) return

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress }
                .background(Scrim.copy(alpha = 0.5f)),
        )
        Column(
            modifier
                .align(if (fromStart) Alignment.CenterStart else Alignment.CenterEnd)
                .fillMaxHeight()
                .width(width)
                .graphicsLayer {
                    val offset = (1f - progress) * width.toPx()
                    translationX = if (fromStart) -offset else offset
                }
                .background(Dark)
                .padding(horizontal = 32.dp, vertical = 27.dp)
                .focusRequester(focus)
                .focusProperties {
                    // The arrow keys do not leave the open panel; requests from code
                    // (e.g. the caller giving focus back after closing) do.
                    onExit = {
                        if (isVisible && requestedFocusDirection.isArrow()) cancelFocusChange()
                    }
                }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

private fun FocusDirection.isArrow(): Boolean =
    this == FocusDirection.Left || this == FocusDirection.Right ||
        this == FocusDirection.Up || this == FocusDirection.Down ||
        this == FocusDirection.Next || this == FocusDirection.Previous
