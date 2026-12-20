package it.homecinema.tv.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import it.homecinema.tv.profile.Active
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.profile.ProfileSession
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/**
 * What is shown while nobody is selected: the picker and, from it, the create screen. [onPick] switches to
 * the chosen (or just created) profile. Nothing is drawn until the registry has been read.
 */
@Composable
fun ProfileGate(session: ProfileSession, onPick: (Active) -> Unit) {
    var loaded by remember { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    // The item left for the create screen, focused again on the way back.
    var focusKey by rememberSaveable { mutableStateOf<String?>(null) }
    val registry by session.profiles.collectAsState()

    LaunchedEffect(Unit) {
        session.loadProfiles()
        loaded = true
    }
    if (!loaded) return

    if (creating) {
        ProfileCreator(
            session = session,
            onCreated = { onPick(Active.User(it)) },
            onCancel = { creating = false },
        )
    } else {
        ProfilePickerScreen(
            profiles = registry.profiles,
            focusKey = PickerLayout.initialKey(PickerLayout.items(registry.profiles), focusKey, registry.lastProfileId),
            onProfile = { onPick(Active.User(it)) },
            onAdd = {
                focusKey = PickerItem.Add.key
                creating = true
            },
            onGuest = { onPick(Active.Guest) },
        )
    }
}

/**
 * The edit screen of the profile in use, with its saving ([onSaved]) and its delete confirmation. The
 * deletion itself is the caller's ([onDelete]), because it leaves this screen.
 */
@Composable
fun ProfileEditor(
    session: ProfileSession,
    profile: Profile,
    onSaved: () -> Unit,
    onCancel: () -> Unit,
    deleteFailed: Boolean,
    onDelete: () -> Unit,
    onDeleteDismiss: () -> Unit,
) {
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val deleteFocus = remember { FocusRequester() }
    val registry by session.profiles.collectAsState()
    val scope = rememberCoroutineScope()

    ProfileEditScreen(
        profiles = registry.profiles,
        saving = saving,
        saveFailed = saveFailed,
        editing = profile,
        deleteModifier = Modifier.focusRequester(deleteFocus),
        onDelete = { confirmDelete = true },
        onSave = { draft ->
            if (saving) return@ProfileEditScreen
            saving = true
            saveFailed = false
            scope.launch {
                val saved = try {
                    session.updateActive(draft.name, draft.avatar, draft.color)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    saveFailed = true
                    null
                }
                if (saved != null) onSaved() else saving = false
            }
        },
        onCancel = { if (!saving) onCancel() },
    )
    if (confirmDelete) {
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

/** The create screen with its saving: [onCreated] receives the new profile, which is not selected yet. */
@Composable
fun ProfileCreator(session: ProfileSession, onCreated: (Profile) -> Unit, onCancel: () -> Unit) {
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val registry by session.profiles.collectAsState()
    val scope = rememberCoroutineScope()

    ProfileEditScreen(
        profiles = registry.profiles,
        saving = saving,
        saveFailed = saveFailed,
        onSave = { draft ->
            if (saving) return@ProfileEditScreen
            saving = true
            saveFailed = false
            scope.launch {
                val profile = try {
                    session.createProfile(draft.name, draft.avatar, draft.color)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    saveFailed = true
                    null
                }
                if (profile != null) onCreated(profile) else saving = false
            }
        },
        // Once saving has started the profile exists: let it finish.
        onCancel = { if (!saving) onCancel() },
    )
}
