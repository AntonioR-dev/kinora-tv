package it.homecinema.tv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import it.homecinema.tv.R
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SectionHeader
import it.homecinema.tv.ui.profile.ActiveAvatar
import it.homecinema.tv.ui.profile.RowAvatar

private const val PROFILE_ROW = 0
private const val AUDIO_ROW = 1
private const val PLAYBACK_ROW = 2
private const val LANGUAGE_ROW = 3
private const val LIBRARY_ROW = 4

/**
 * [profile] is the profile in use, null for the guest, who cannot change the personal settings.
 * The screen does not scroll: its content must stay within the height of the screen.
 */
@Composable
fun SettingsScreen(
    profile: Profile?,
    hasFolder: Boolean,
    status: ScanStatus,
    lastScanMs: Long?,
    onProfiles: () -> Unit,
    onAudioSubtitles: () -> Unit,
    onPlayback: () -> Unit,
    onLanguage: () -> Unit,
    onLibrary: () -> Unit,
) {
    val requesters = remember { List(5) { FocusRequester() } }
    // The row that opened a screen: Back returns to it.
    var opened by rememberSaveable { mutableIntStateOf(PROFILE_ROW) }
    val ctx = LocalContext.current
    var launchAnimation by remember { mutableStateOf(UiPrefs.launchAnimation(ctx)) }

    fun row(index: Int) = Modifier.focusRequester(requesters[index])
    fun open(index: Int, action: () -> Unit): () -> Unit = {
        opened = index
        action()
    }

    ScreenScaffold(stringResource(R.string.settings)) {
        val guest = profile == null
        MenuRow(
            label = profile?.name ?: stringResource(R.string.profiles_guest),
            onClick = open(PROFILE_ROW, onProfiles),
            modifier = row(PROFILE_ROW),
            value = stringResource(if (guest) R.string.profiles_guest_note else R.string.profiles_title),
            leadingContent = { RowAvatar { ActiveAvatar(profile, 40.dp) } },
        )
        SectionHeader(
            stringResource(R.string.settings_this_profile),
            note = if (guest) stringResource(R.string.settings_guest_locked) else null,
        )
        MenuRow(
            stringResource(R.string.settings_audio_subtitles),
            open(AUDIO_ROW, onAudioSubtitles),
            row(AUDIO_ROW),
            value = audioSubtitlesValue(remember { PlaybackPrefs.loadTracks(ctx) }),
            enabled = !guest,
        )
        MenuRow(
            stringResource(R.string.settings_playback),
            open(PLAYBACK_ROW, onPlayback),
            row(PLAYBACK_ROW),
            enabled = !guest,
        )
        MenuRow(
            stringResource(R.string.language_title),
            open(LANGUAGE_ROW, onLanguage),
            row(LANGUAGE_ROW),
            value = currentLanguageLabel(),
            enabled = !guest,
        )
        SectionHeader(stringResource(R.string.settings_all_profiles))
        MenuRow(
            stringResource(R.string.settings_library),
            open(LIBRARY_ROW, onLibrary),
            row(LIBRARY_ROW),
            value = libraryValue(hasFolder, status, lastScanMs),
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
    InitialFocus(requesters[opened])
}

/** State of the library in one line; null before the first update of a saved folder. */
@Composable
private fun libraryValue(hasFolder: Boolean, status: ScanStatus, lastScanMs: Long?): String? = when {
    !hasFolder -> stringResource(R.string.library_value_no_folder)
    status is ScanStatus.Scanning -> stringResource(R.string.library_value_updating)
    status is ScanStatus.Matching -> stringResource(R.string.home_status_matching, status.done, status.total)
    else -> lastScanMs?.let { stringResource(R.string.library_updated, libraryDateText(it)) }
}
