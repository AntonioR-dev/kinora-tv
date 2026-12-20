package it.homecinema.tv.ui.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.profile.ProfileRules
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.Light

/**
 * Settings > Profiles. [profile] is the profile in use, the only one that can be edited or deleted; null
 * for the guest. The others can be switched to, and new ones created while there is room.
 */
@Composable
fun ProfilesScreen(
    profile: Profile?,
    profiles: List<Profile>,
    onEdit: () -> Unit,
    onSwitch: (Profile) -> Unit,
    onAdd: () -> Unit,
    deleteFailed: Boolean,
    onDelete: () -> Unit,
    onDeleteDismiss: () -> Unit,
) {
    val others = profiles.filter { it.id != profile?.id }
    val canAdd = profiles.size < ProfileRules.MAX_PROFILES
    val firstFocus = remember { FocusRequester() }
    val deleteFocus = remember { FocusRequester() }
    var confirmDelete by remember { mutableStateOf(false) }

    ScreenScaffold(stringResource(R.string.profiles_title)) {
        Header(profile)
        Spacer(Modifier.height(16.dp))
        // Scrolls when the list of profiles is long; the header stays.
        Column(Modifier.verticalScroll(rememberScrollState())) {
            @Composable
            fun addRow(label: Int, modifier: Modifier = Modifier) {
                MenuRow(
                    label = stringResource(label),
                    onClick = { if (canAdd) onAdd() },
                    modifier = modifier,
                    value = if (canAdd) null else stringResource(R.string.profiles_max, ProfileRules.MAX_PROFILES),
                    leadingContent = { RowAvatar { AddAvatar(32.dp) } },
                    enabled = canAdd,
                )
            }

            if (profile != null) {
                MenuRow(stringResource(R.string.profiles_edit), onEdit, Modifier.focusRequester(firstFocus))
                MenuRow(
                    stringResource(R.string.profiles_delete),
                    { confirmDelete = true },
                    Modifier.focusRequester(deleteFocus),
                )
            } else {
                addRow(R.string.profiles_create, if (canAdd) Modifier.focusRequester(firstFocus) else Modifier)
            }
            if (others.isNotEmpty()) {
                Text(
                    stringResource(R.string.profiles_others),
                    style = MaterialTheme.typography.labelLarge,
                    color = Light.copy(alpha = 0.6f),
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp),
                )
                others.forEachIndexed { index, other ->
                    // A guest who cannot create starts on the first profile.
                    val first = profile == null && !canAdd && index == 0
                    MenuRow(
                        label = other.name,
                        onClick = { onSwitch(other) },
                        modifier = if (first) Modifier.focusRequester(firstFocus) else Modifier,
                        leadingContent = { RowAvatar { ProfileAvatar(other.avatar, other.name, other.color, 32.dp) } },
                    )
                }
            }
            // Not at the maximum: a disabled row cannot take focus, so the list would never scroll down to it.
            if (profile != null && canAdd) addRow(R.string.profiles_add)
        }
    }
    InitialFocus(firstFocus)

    if (confirmDelete && profile != null) {
        DeleteProfileDialog(
            name = profile.name,
            failed = deleteFailed,
            onDelete = onDelete,
            onCancel = {
                confirmDelete = false
                onDeleteDismiss()
                runCatching { deleteFocus.requestFocus() }
            },
        )
    }
}

/** The avatar with the check, the name and what this access is. */
@Composable
private fun Header(profile: Profile?) {
    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(96.dp)) {
            ActiveAvatar(profile, 96.dp)
            CurrentBadge(96.dp * 0.3f, Modifier.align(Alignment.BottomEnd).offset(1.dp, 1.dp))
        }
        Spacer(Modifier.width(20.dp))
        Column {
            Text(
                profile?.name ?: stringResource(R.string.profiles_guest),
                style = MaterialTheme.typography.headlineMedium,
                color = Light,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(if (profile != null) R.string.profiles_current else R.string.profiles_guest_note),
                style = MaterialTheme.typography.bodyMedium,
                color = Light.copy(alpha = 0.6f),
            )
        }
    }
}
