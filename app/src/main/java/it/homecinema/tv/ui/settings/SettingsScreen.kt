package it.homecinema.tv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold

@Composable
fun SettingsScreen(onNetwork: () -> Unit, onExternal: () -> Unit, onLanguage: () -> Unit, onSubtitles: () -> Unit) {
    val focus = remember { FocusRequester() }
    val ctx = LocalContext.current
    var launchAnimation by remember { mutableStateOf(UiPrefs.launchAnimation(ctx)) }
    ScreenScaffold(stringResource(R.string.settings)) {
        MenuRow(stringResource(R.string.network), onNetwork, Modifier.focusRequester(focus))
        MenuRow(stringResource(R.string.settings_external_title), onExternal)
        MenuRow(stringResource(R.string.language_title), onLanguage, value = currentLanguageLabel())
        MenuRow(
            stringResource(R.string.settings_subtitles),
            onSubtitles,
            value = stringResource(SubtitlesLogic.styleLabel(remember { SubtitlePrefs.load(ctx) })),
        )
        MenuRow(
            stringResource(R.string.settings_launch_animation),
            {
                launchAnimation = !launchAnimation
                UiPrefs.setLaunchAnimation(ctx, launchAnimation)
            },
            value = stringResource(if (launchAnimation) R.string.settings_on else R.string.settings_off),
        )
    }
    InitialFocus(focus)
}
