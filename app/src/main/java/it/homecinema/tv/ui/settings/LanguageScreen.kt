package it.homecinema.tv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import it.homecinema.tv.BuildConfig
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold

/** Language choice: System plus [AppLanguages]. The current one is marked with a check. */
@Composable
fun LanguageScreen(onChosen: (String) -> Unit) {
    val context = LocalContext.current
    val current = remember { LanguagePrefs.get(context) }
    val focus = remember { FocusRequester() }
    val options = remember { AppLanguages.available(BuildConfig.DEBUG) }
    val check = "✓"
    ScreenScaffold(stringResource(R.string.language_title)) {
        MenuRow(
            stringResource(R.string.language_system),
            { onChosen(AppLanguages.SYSTEM) },
            Modifier.focusRequester(focus),
            value = if (current == AppLanguages.SYSTEM) check else null,
        )
        options.forEach { lang ->
            MenuRow(lang.nativeName, { onChosen(lang.tag) }, value = if (current == lang.tag) check else null)
        }
    }
    InitialFocus(focus)
}

/** Label for the Settings row: the native name of the saved language, or "System". */
@Composable
fun currentLanguageLabel(): String {
    val context = LocalContext.current
    // Read once per composition entry; the language screen recreates the activity after a change.
    val saved = remember(context) { LanguagePrefs.get(context) }
    val name = AppLanguages.available(BuildConfig.DEBUG).firstOrNull { it.tag == saved }?.nativeName
    return name ?: stringResource(R.string.language_system)
}
