package it.homecinema.tv.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.Light

/** Who is contacted, when and with what: the same facts as the README. */
@Composable
fun PrivacyScreen() {
    val scroll = rememberScrollState()
    ScreenScaffold(stringResource(R.string.about_privacy)) {
        Column(Modifier.fillMaxSize().keyScroll(scroll).verticalScroll(scroll).padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.privacy_intro), style = MaterialTheme.typography.bodyLarge, color = Light)
            Service(stringResource(R.string.privacy_source_title), R.string.privacy_source)
            Service("plex.tv", R.string.privacy_plextv)
            Service("Jellyfin", R.string.privacy_jellyfin)
            Service("TMDB", R.string.privacy_tmdb)
            Service("TheIntroDB", R.string.privacy_introdb)
            Service("GitHub", R.string.privacy_github)
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Light.copy(alpha = 0.12f)))
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.privacy_footer),
                style = MaterialTheme.typography.bodySmall,
                color = Light.copy(alpha = 0.6f),
            )
        }
    }
}

@Composable
private fun Service(name: String, @StringRes text: Int) {
    Spacer(Modifier.height(14.dp))
    Text(name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = Light)
    Spacer(Modifier.height(2.dp))
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = Light.copy(alpha = 0.7f))
}
