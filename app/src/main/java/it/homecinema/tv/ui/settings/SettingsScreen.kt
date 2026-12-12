package it.homecinema.tv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import it.homecinema.tv.R
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold

@Composable
fun SettingsScreen(onNetwork: () -> Unit, onTmdb: () -> Unit, onLanguage: () -> Unit, tmdb: TmdbAvailability) {
    val focus = remember { FocusRequester() }
    ScreenScaffold(stringResource(R.string.settings)) {
        MenuRow(stringResource(R.string.network), onNetwork, Modifier.focusRequester(focus))
        MenuRow(
            stringResource(R.string.tmdb_settings_title),
            onTmdb,
            value = stringResource(
                when (tmdb) {
                    TmdbAvailability.AVAILABLE -> R.string.tmdb_settings_status_configured
                    TmdbAvailability.NO_KEY -> R.string.tmdb_settings_status_none
                    TmdbAvailability.INVALID_KEY -> R.string.tmdb_settings_status_invalid
                    TmdbAvailability.UNREACHABLE -> R.string.tmdb_settings_status_unreachable
                },
            ),
        )
        MenuRow(stringResource(R.string.language_title), onLanguage, value = currentLanguageLabel())
    }
    InitialFocus(focus)
}
