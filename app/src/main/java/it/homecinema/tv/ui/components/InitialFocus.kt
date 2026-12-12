package it.homecinema.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.delay

private const val FOCUS_DELAY_MS = 150L

/**
 * Gives focus to an element as soon as the screen is drawn. Waiting for the first
 * frame avoids the focus being assigned without being highlighted.
 *
 * [reset]: for a screen whose only focusable element receives focus on its own right after entry,
 * before it can draw it (requesting focus again is then a no-op and no highlight appears). Clears
 * the focus first so the request is a real focus change.
 */
@Composable
fun InitialFocus(requester: FocusRequester, key: Any? = Unit, enabled: Boolean = true, reset: Boolean = false) {
    val focusManager = LocalFocusManager.current
    LaunchedEffect(key, enabled) {
        if (enabled) {
            withFrameNanos { }
            // After the key press that opened the screen: focus given too early may not be drawn.
            delay(FOCUS_DELAY_MS)
            if (reset) {
                focusManager.clearFocus()
                withFrameNanos { }
            }
            runCatching { requester.requestFocus() }
        }
    }
}
