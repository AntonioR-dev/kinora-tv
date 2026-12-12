package it.homecinema.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.delay

private const val FOCUS_DELAY_MS = 150L

/**
 * Gives focus to an element as soon as the screen is drawn. Waiting for the first
 * frame avoids the focus being assigned without being highlighted.
 */
@Composable
fun InitialFocus(requester: FocusRequester, key: Any? = Unit, enabled: Boolean = true) {
    LaunchedEffect(key, enabled) {
        if (enabled) {
            withFrameNanos { }
            // After the key press that opened the screen: focus given too early may not be drawn.
            delay(FOCUS_DELAY_MS)
            runCatching { requester.requestFocus() }
        }
    }
}
