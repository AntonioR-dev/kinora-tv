@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.Light

/** Autoplay of the next episode, countdown and skip step: OK goes to the next value. */
@Composable
fun PlaybackSettingsScreen() {
    val focus = remember { FocusRequester() }
    val ctx = LocalContext.current
    var settings by remember { mutableStateOf(PlaybackPrefs.load(ctx)) }

    fun change(next: PlaybackSettings) {
        settings = next
        PlaybackPrefs.save(ctx, next)
    }

    ScreenScaffold(stringResource(R.string.settings_playback)) {
        MenuRow(
            stringResource(R.string.playback_autoplay),
            { change(settings.toggleAutoplay()) },
            Modifier.focusRequester(focus),
            value = stringResource(if (settings.autoplay) R.string.settings_on else R.string.settings_off),
        )
        MenuRow(
            stringResource(R.string.playback_countdown),
            { change(settings.nextLead()) },
            value = stringResource(R.string.playback_seconds, settings.leadSeconds),
        )
        MenuRow(
            stringResource(R.string.playback_seek_step),
            { change(settings.nextSeekStep()) },
            value = stringResource(R.string.playback_seek_value, settings.seekStep.backSeconds, settings.seekStep.forwardSeconds),
        )
        Spacer(Modifier.height(16.dp))
        Note(
            pluralStringResource(
                if (settings.autoplay) R.plurals.playback_auto_note else R.plurals.playback_manual_note,
                settings.leadSeconds,
                settings.leadSeconds,
            ),
        )
        Note(stringResource(R.string.playback_hold_note))
    }
    InitialFocus(focus)
}

@Composable
internal fun Note(text: String) {
    Text(
        text,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = Light.copy(alpha = 0.6f),
    )
}
