@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.library.tmdb.KeyCheck
import it.homecinema.tv.library.tmdb.KeySource
import it.homecinema.tv.library.tmdb.MetadataLanguage
import it.homecinema.tv.library.tmdb.MetadataLanguageSetting
import it.homecinema.tv.library.tmdb.SubmitResult
import it.homecinema.tv.library.tmdb.TmdbKeyManager
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class KeyStatus { UNKNOWN, CHECKING, VALID, INVALID, UNREACHABLE }

private const val MASK = "••••••••"

/**
 * TMDb key settings. The key itself is never shown or pre-filled: not in the dialog, not in the rows,
 * not even its last characters.
 *
 * @param onKeySaved a key was saved (VALID, or UNREACHABLE when TMDb could not be asked)
 * @param onKeyRemoved the user key was deleted (the build key, if any, is in use now)
 * @param onVerified result of a check of the key in use (also the automatic one on opening)
 * @param metaLanguage the saved metadata language choice, shown in its own row (see [MetadataLanguageScreen])
 * @param workScope outlives this screen: saving or removing a key (and the callbacks that follow) must finish
 *   even if the user presses Back while TMDb is being asked
 */
@Composable
fun TmdbKeyScreen(
    keys: TmdbKeyManager,
    onKeySaved: (KeyCheck) -> Unit,
    onKeyRemoved: () -> Unit,
    onVerified: (KeyCheck) -> Unit,
    workScope: CoroutineScope,
    metaLanguage: MetadataLanguageSetting,
    onMetaLanguage: () -> Unit,
    /** The guest cannot change the metadata language (the key stays usable: it is shared). */
    metaLanguageLocked: Boolean = false,
) {
    val effective by keys.state.collectAsState()
    var status by remember { mutableStateOf(KeyStatus.UNKNOWN) }
    var message by remember { mutableStateOf<Int?>(null) }
    var dialog by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var verifyJob by remember { mutableStateOf<Job?>(null) }
    var writeJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val firstFocus = remember { FocusRequester() }
    val confirmFocus = remember { FocusRequester() }

    BackHandler(enabled = confirmRemove) { confirmRemove = false }

    fun writing() = writeJob?.isActive == true

    suspend fun verifyNow() {
        status = KeyStatus.CHECKING
        val check = keys.verifyCurrent()
        if (check == null) {
            status = KeyStatus.UNKNOWN
            return
        }
        status = when (check) {
            KeyCheck.VALID -> KeyStatus.VALID
            KeyCheck.INVALID -> KeyStatus.INVALID
            KeyCheck.UNREACHABLE -> KeyStatus.UNREACHABLE
        }
        onVerified(check)
    }

    fun verify() {
        // A save or removal in progress decides the key in use: do not interrupt it, and do not check meanwhile.
        if (writing()) return
        verifyJob?.cancel()
        verifyJob = scope.launch { verifyNow() }
    }

    fun submit(raw: String) {
        if (writing()) return
        message = null
        verifyJob?.cancel()
        writeJob = workScope.launch {
            status = KeyStatus.CHECKING
            val result = keys.submit(raw)
            status = KeyStatus.UNKNOWN
            when (result) {
                SubmitResult.BadFormat -> message = R.string.tmdb_settings_bad_format
                SubmitResult.Rejected -> message = R.string.tmdb_settings_rejected
                SubmitResult.SaveFailed -> message = R.string.tmdb_settings_save_failed
                is SubmitResult.Saved -> {
                    status = if (result.check == KeyCheck.VALID) KeyStatus.VALID else KeyStatus.UNREACHABLE
                    message = if (result.check == KeyCheck.VALID) {
                        R.string.tmdb_settings_saved
                    } else {
                        R.string.tmdb_settings_saved_unverified
                    }
                    onKeySaved(result.check)
                }
            }
            // A refused or malformed entry leaves the previous key in force: show how it stands.
            if (result !is SubmitResult.Saved && keys.state.value.source != KeySource.NONE) verifyNow()
        }
    }

    fun remove() {
        if (writing()) return
        verifyJob?.cancel()
        writeJob = workScope.launch {
            if (keys.remove()) {
                message = null
                status = KeyStatus.UNKNOWN
                onKeyRemoved()
                if (keys.state.value.source != KeySource.NONE) verifyNow()
            } else {
                message = R.string.tmdb_settings_remove_failed
            }
        }
    }

    // Automatic check when the screen opens, once, if a key is in use.
    LaunchedEffect(Unit) {
        keys.load()
        if (keys.state.value.source != KeySource.NONE) verify()
    }

    if (confirmRemove) {
        ScreenScaffold(stringResource(R.string.tmdb_settings_title)) {
            Text(stringResource(R.string.tmdb_settings_remove_message), color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(8.dp))
            MenuRow(stringResource(R.string.cancel), { confirmRemove = false }, Modifier.focusRequester(confirmFocus))
            MenuRow(stringResource(R.string.tmdb_settings_remove_yes), {
                confirmRemove = false
                remove()
            })
        }
        InitialFocus(confirmFocus, key = confirmRemove)
        return
    }

    val source = effective.source
    val languageChoice by metaLanguage.choice.collectAsState()
    // "Same as the interface" shows the language it resolves to (the interface language really shown).
    val systemName = MetadataLanguage.SUPPORTED.first { it.tag == metaLanguage.systemNow() }.nativeName
    val statusRes: Int = when {
        source == KeySource.NONE -> R.string.tmdb_settings_status_none
        else -> when (status) {
            KeyStatus.CHECKING -> R.string.tmdb_settings_status_checking
            KeyStatus.VALID -> R.string.tmdb_settings_status_valid
            KeyStatus.INVALID -> R.string.tmdb_settings_status_invalid
            KeyStatus.UNREACHABLE -> R.string.tmdb_settings_status_unreachable
            KeyStatus.UNKNOWN -> 0
        }
    }

    ScreenScaffold(stringResource(R.string.tmdb_settings_title)) {
        MenuRow(
            label = stringResource(R.string.tmdb_settings_status),
            onClick = { if (source != KeySource.NONE) verify() },
            value = if (statusRes != 0) stringResource(statusRes) else "—",
        )
        MenuRow(
            label = stringResource(R.string.tmdb_settings_source),
            onClick = {},
            value = when (source) {
                KeySource.USER -> stringResource(R.string.tmdb_settings_source_user)
                KeySource.BUILD -> stringResource(R.string.tmdb_settings_source_build)
                KeySource.NONE -> "—"
            },
        )
        MenuRow(
            label = stringResource(if (source == KeySource.USER) R.string.tmdb_settings_change else R.string.tmdb_settings_enter),
            onClick = { dialog = true },
            modifier = Modifier.focusRequester(firstFocus),
            value = if (source == KeySource.USER) MASK else null,
        )
        if (source != KeySource.NONE) {
            MenuRow(stringResource(R.string.tmdb_settings_verify), { verify() })
        }
        if (source == KeySource.USER) {
            MenuRow(stringResource(R.string.tmdb_settings_remove), { confirmRemove = true })
        }
        MenuRow(
            label = stringResource(R.string.tmdb_meta_language_title),
            onClick = onMetaLanguage,
            value = MetadataLanguage.SUPPORTED.firstOrNull { it.tag == languageChoice }?.nativeName
                ?: stringResource(R.string.tmdb_meta_language_system_with, systemName),
            supporting = if (metaLanguageLocked) stringResource(R.string.profiles_guest_locked) else null,
            enabled = !metaLanguageLocked,
        )
        message?.let {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(it), color = MaterialTheme.colorScheme.onBackground)
        }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.tmdb_settings_help),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.tmdb_attribution),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    InitialFocus(firstFocus)

    if (dialog) {
        TextEntryDialog(
            label = stringResource(R.string.tmdb_settings_field_label),
            initial = "",
            secret = true,
            revealable = true,
            onConfirm = { raw ->
                dialog = false
                submit(raw)
            },
            onDismiss = { dialog = false },
        )
    }
}
