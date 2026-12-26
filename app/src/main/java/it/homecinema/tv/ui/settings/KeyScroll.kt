package it.homecinema.tv.ui.settings

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import it.homecinema.tv.ui.components.InitialFocus
import kotlinx.coroutines.launch

/** Part of the visible height that one press scrolls. */
private const val SCROLL_PART = 0.8f

/**
 * For a page of plain text: nothing in it takes focus, so the list would never move. The container itself is
 * focused and Up and Down scroll [state].
 */
@Composable
internal fun Modifier.keyScroll(state: ScrollableState): Modifier {
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var height by remember { mutableIntStateOf(0) }
    // Single focusable on the screen: reset first (see InitialFocus).
    InitialFocus(focus, reset = true)
    return onSizeChanged { height = it.height }
        .onKeyEvent { event ->
            val direction = when (event.key) {
                Key.DirectionUp -> -1
                Key.DirectionDown -> 1
                else -> return@onKeyEvent false
            }
            if (event.type == KeyEventType.KeyDown) {
                scope.launch { state.animateScrollBy(direction * height * SCROLL_PART) }
            }
            true
        }
        .focusRequester(focus)
        .focusable()
}
