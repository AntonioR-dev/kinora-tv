package it.homecinema.tv.ui.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold

/** Temporary choice screen for the technical test of phase F1. */
@Composable
fun VideoActionsScreen(name: String, onPlay: () -> Unit, onSpeedTest: () -> Unit) {
    val focus = remember { FocusRequester() }
    ScreenScaffold(name) {
        MenuRow(stringResource(R.string.play), onPlay, Modifier.focusRequester(focus))
        MenuRow(stringResource(R.string.speed_test), onSpeedTest)
    }
    InitialFocus(focus)
}
