package it.homecinema.tv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import it.homecinema.tv.R
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold

/** External databases: TMDb (key status) and TheIntroDB (on/off), each opening its own screen. */
@Composable
fun ExternalDatabasesScreen(onTmdb: () -> Unit, onTheIntroDb: () -> Unit, tmdb: TmdbAvailability) {
    val focus = remember { FocusRequester() }
    val ctx = LocalContext.current
    // Read once on entry; the TheIntroDB screen is a separate destination, so this is recomposed on return.
    val online = remember { PlayerPrefs.onlineSegments(ctx) }
    ScreenScaffold(stringResource(R.string.settings_external_title)) {
        MenuRow(
            stringResource(R.string.tmdb_settings_title),
            onTmdb,
            Modifier.focusRequester(focus),
            value = stringResource(
                when (tmdb) {
                    TmdbAvailability.AVAILABLE -> R.string.tmdb_settings_status_configured
                    TmdbAvailability.NO_KEY -> R.string.tmdb_settings_status_none
                    TmdbAvailability.INVALID_KEY -> R.string.tmdb_settings_status_invalid
                    TmdbAvailability.UNREACHABLE -> R.string.tmdb_settings_status_unreachable
                },
            ),
        )
        MenuRow(
            stringResource(R.string.settings_theintrodb_title),
            onTheIntroDb,
            value = stringResource(if (online) R.string.settings_on else R.string.settings_off),
        )
    }
    InitialFocus(focus)
}
