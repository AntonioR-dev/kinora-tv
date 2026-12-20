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
import androidx.compose.ui.unit.dp
import it.homecinema.tv.R
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.profile.ActiveAvatar
import it.homecinema.tv.ui.profile.RowAvatar

/** [profile] is the profile in use, null for the guest, who cannot change the personal settings. */
@Composable
fun SettingsScreen(
    profile: Profile?,
    onProfiles: () -> Unit,
    onNetwork: () -> Unit,
    onExternal: () -> Unit,
    onLanguage: () -> Unit,
    onSubtitles: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val ctx = LocalContext.current
    var launchAnimation by remember { mutableStateOf(UiPrefs.launchAnimation(ctx)) }
    ScreenScaffold(stringResource(R.string.settings)) {
        val guest = profile == null
        val locked = if (guest) stringResource(R.string.profiles_guest_locked) else null
        MenuRow(
            label = profile?.name ?: stringResource(R.string.profiles_guest),
            onClick = onProfiles,
            modifier = Modifier.focusRequester(focus),
            value = stringResource(if (guest) R.string.profiles_guest_note else R.string.profiles_title),
            leadingContent = { RowAvatar { ActiveAvatar(profile, 40.dp) } },
        )
        MenuRow(stringResource(R.string.network), onNetwork)
        MenuRow(stringResource(R.string.settings_external_title), onExternal)
        MenuRow(
            stringResource(R.string.language_title),
            onLanguage,
            value = currentLanguageLabel(),
            supporting = locked,
            enabled = !guest,
        )
        MenuRow(
            stringResource(R.string.settings_subtitles),
            onSubtitles,
            value = stringResource(SubtitlesLogic.styleLabel(remember { SubtitlePrefs.load(ctx) })),
            supporting = locked,
            enabled = !guest,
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
