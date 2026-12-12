@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.segments.SegmentsGraph
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** TheIntroDB: on/off switch for the online skip intro / recap lookup, with the privacy note and a short description. */
@Composable
fun TheIntroDbScreen() {
    val focus = remember { FocusRequester() }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var online by remember { mutableStateOf(PlayerPrefs.onlineSegments(ctx)) }
    ScreenScaffold(stringResource(R.string.settings_theintrodb_title)) {
        MenuRow(
            stringResource(R.string.settings_skip_intro_toggle),
            {
                online = !online
                PlayerPrefs.setOnlineSegments(ctx, online)
                // Turning the lookup off also forgets the cached answers (they list watched episodes).
                if (!online) scope.launch { withContext(NonCancellable) { SegmentsGraph.clearCache(ctx) } }
            },
            Modifier.focusRequester(focus),
            value = stringResource(if (online) R.string.settings_on else R.string.settings_off),
        )
        Text(
            stringResource(R.string.settings_skip_online_privacy),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = Light.copy(alpha = 0.6f),
        )
        Text(
            stringResource(R.string.settings_theintrodb_about),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = Light.copy(alpha = 0.6f),
        )
    }
    // Single focusable on the screen: Compose hands it focus before it can draw it, so reset first.
    InitialFocus(focus, reset = true)
}
