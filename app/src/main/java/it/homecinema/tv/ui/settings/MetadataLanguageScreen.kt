package it.homecinema.tv.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.library.tmdb.MetadataLanguage
import it.homecinema.tv.library.tmdb.MetadataLanguageSetting
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold

/**
 * Metadata language choice: "Same as the interface" (default) plus [MetadataLanguage.SUPPORTED] (native
 * names, never translated). The current one is marked with a check; [onChosen] gets the saved value.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MetadataLanguageScreen(setting: MetadataLanguageSetting, onChosen: (String) -> Unit) {
    val current by setting.choice.collectAsState()
    val focus = remember { FocusRequester() }
    val check = "\u2713"
    val systemName = MetadataLanguage.SUPPORTED.first { it.tag == setting.systemNow() }.nativeName
    ScreenScaffold(stringResource(R.string.tmdb_meta_language_title)) {
        MenuRow(
            stringResource(R.string.tmdb_meta_language_system_with, systemName),
            { onChosen(MetadataLanguage.SYSTEM) },
            Modifier.focusRequester(focus),
            value = if (current == MetadataLanguage.SYSTEM) check else null,
        )
        MetadataLanguage.SUPPORTED.forEach { lang ->
            MenuRow(lang.nativeName, { onChosen(lang.tag) }, value = if (current == lang.tag) check else null)
        }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.tmdb_meta_language_help),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    InitialFocus(focus)
}
