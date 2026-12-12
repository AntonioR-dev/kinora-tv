package it.homecinema.tv.ui.settings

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

@Composable
fun SettingsScreen(onNetwork: () -> Unit, onExternal: () -> Unit, onLanguage: () -> Unit) {
    val focus = remember { FocusRequester() }
    ScreenScaffold(stringResource(R.string.settings)) {
        MenuRow(stringResource(R.string.network), onNetwork, Modifier.focusRequester(focus))
        MenuRow(stringResource(R.string.settings_external_title), onExternal)
        MenuRow(stringResource(R.string.language_title), onLanguage, value = currentLanguageLabel())
    }
    InitialFocus(focus)
}
