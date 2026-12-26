package it.homecinema.tv.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import it.homecinema.tv.BuildConfig
import it.homecinema.tv.R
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
private const val ABOUT_ROW = 5

/**
 * [profile] is the profile in use, null for the guest, who cannot change the personal settings.
 * The rows scroll under the title. [availableVersion]: a newer release, shown instead of the installed version.
 */
@Composable
fun SettingsScreen(
    profile: Profile?,
    /** The source of the library in use; null = none. */
    sourceName: String?,
    onProfiles: () -> Unit,
    onAudioSubtitles: () -> Unit,
    onPlayback: () -> Unit,
    onLanguage: () -> Unit,
    onLibrary: () -> Unit,
    availableVersion: String?,
    onAbout: () -> Unit,
) {
    val requesters = remember { List(6) { FocusRequester() } }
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
        Column(Modifier.verticalScroll(rememberScrollState())) {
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
            // For the guest too: the choice of a source lasts for the session.
            MenuRow(
                stringResource(R.string.settings_library),
                open(LIBRARY_ROW, onLibrary),
                row(LIBRARY_ROW),
                value = sourceName ?: stringResource(R.string.source_none),
            )
            SectionHeader(stringResource(R.string.settings_all_profiles))
            MenuRow(
                stringResource(R.string.settings_launch_animation),
                {
                    launchAnimation = !launchAnimation
                    UiPrefs.setLaunchAnimation(ctx, launchAnimation)
                },
                value = stringResource(if (launchAnimation) R.string.settings_on else R.string.settings_off),
            )
            MenuRow(
                stringResource(R.string.about_settings_row),
                open(ABOUT_ROW, onAbout),
                row(ABOUT_ROW),
                value = availableVersion?.let { stringResource(R.string.update_available_value, it) }
                    ?: BuildConfig.VERSION_NAME,
            )
        }
    }
    InitialFocus(requesters[opened])
}
