package it.homecinema.tv.ui.settings

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.SmbBrowser
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.SmbStage
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.data.smb.smbLogDescription
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.source.LocalBackend
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.source.SavedSource
import it.homecinema.tv.ui.components.ConfirmDialog
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.explorer.localName
import it.homecinema.tv.ui.explorer.timedRead
import it.homecinema.tv.ui.explorer.volumeName
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private sealed interface Verify {
    data object Idle : Verify
    data object Running : Verify
    data class Ok(val count: Int) : Verify
    data class Failed(@StringRes val message: Int) : Verify
}

/**
 * Checks that the folder of [server] can be read, on a connection of its own: a running scan or the player keep
 * theirs, also when they use another source.
 */
private suspend fun check(server: SmbServer): Verify {
    // Never sent to the server: repeated blank logins could lock the account.
    if (server.needsSignIn) return Verify.Failed(R.string.error_login)
    val browser = SmbBrowser()
    var stage = SmbStage.CONNECT
    return try {
        withTimeoutOrNull(LIST_TIMEOUT_MS) {
            val auth = SmbBrowser.credentials(server.guest, server.username, server.password, server.domain)
            browser.open(server.host, auth, server.guest)
            stage = SmbStage.FOLDER
            val summary = browser.listFolders(server.share, server.folder).summary
            Verify.Ok(summary.folders + summary.videos)
        } ?: Verify.Failed(R.string.error_slow)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("FilmPerf", "smb verify failed: ${smbLogDescription(e)}")
        Verify.Failed(smbErrorMessage(e, server.guest, stage))
    } finally {
        // Also when the screen is left during the check: the connection must not stay open.
        withContext(NonCancellable + Dispatchers.IO) { browser.close() }
    }
}

/** Access, drive and a listing of the folder; no scan is started. */
private suspend fun checkLocal(backend: LocalBackend, source: LocalSource): Verify {
    val result = timedRead {
        backend.ensureAvailable(source)
        backend.lister(source).list(source.folder).size
    } ?: return Verify.Failed(R.string.local_folder_unreadable)
    return result.fold(
        onSuccess = { Verify.Ok(it) },
        onFailure = { Verify.Failed(backend.problem(it).message) },
    )
}

/**
 * One saved source (from the source list or the Network screen). [profileName] null = the guest.
 * [movies]/[shows]: what its saved library holds. [otherUsers] is asked when "Remove" is chosen: the names of the
 * other profiles that read this source. [onOpen] null = its folder cannot be opened from here.
 */
@Composable
fun SourceDetailScreen(
    source: SavedSource,
    inUse: Boolean,
    profileName: String?,
    movies: Int,
    shows: Int,
    scanStatus: ScanStatus,
    useFailed: Boolean,
    removeFailed: Boolean,
    /** The source with its password, for the connection check. */
    withPassword: suspend () -> SmbServer?,
    otherUsers: suspend () -> List<String>,
    onUse: () -> Unit,
    onChangeFolder: () -> Unit,
    onRemove: () -> Unit,
    onOpen: ((SmbServer) -> Unit)?,
) {
    val server = source.server
    val local = source.local
    val context = LocalContext.current.applicationContext
    val actions = sourceActions(
        usable = server != null || local != null,
        guest = profileName == null,
        browsable = onOpen != null,
    )
    var last by rememberSaveable { mutableStateOf<SourceAction?>(null) }
    var verify by remember { mutableStateOf<Verify>(Verify.Idle) }
    var verifying by remember { mutableStateOf<Job?>(null) }
    // Non-null while the removal is being confirmed: the other profiles using the source.
    var confirm by remember { mutableStateOf<List<String>?>(null) }
    val scope = rememberCoroutineScope()
    val requesters = remember { SourceAction.entries.associateWith { FocusRequester() } }
    val focused = sourceActionFocus(actions, inUse, last)
    val name = server?.let(::folderName) ?: local?.let { localName(it) } ?: source.type

    fun row(action: SourceAction) = Modifier.focusRequester(requesters.getValue(action))

    fun runVerify() {
        if (verify == Verify.Running) return
        verify = Verify.Running
        verifying = scope.launch {
            val result = if (local != null) {
                checkLocal(LocalBackend(context), local)
            } else {
                val full = withPassword()
                if (full == null) Verify.Failed(R.string.error_generic) else check(full)
            }
            // A cancelled check says nothing.
            ensureActive()
            verify = result
        }
    }

    /** "Use" and "Remove" end a running check and clear its result. */
    fun dropVerify() {
        verifying?.cancel()
        verify = Verify.Idle
    }

    ScreenScaffold(name) {
        Text(
            server?.let(::sourcePath)
                ?: local?.let { localFolderPath(volumeName(it.volumeId, it.volumeLabel), it.folder) }
                ?: stringResource(R.string.source_unsupported),
            style = MaterialTheme.typography.bodyLarge,
            color = Light,
        )
        val counts = listOfNotNull(
            movies.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.catalog_movies, it, it) },
            shows.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.catalog_shows, it, it) },
        )
        val use = when {
            profileName == null ->
                stringResource(if (inUse) R.string.source_in_use_guest else R.string.source_not_in_use_guest)
            inUse -> stringResource(R.string.source_in_use, profileName)
            else -> stringResource(R.string.source_not_in_use, profileName)
        }
        SecondaryText((counts + use).joinToString("  ·  "))
        val status = when (val v = verify) {
            Verify.Running -> stringResource(R.string.verify_running)
            is Verify.Ok -> pluralStringResource(R.plurals.verify_ok, v.count, v.count)
            is Verify.Failed -> stringResource(v.message)
            Verify.Idle -> when {
                removeFailed -> stringResource(R.string.error_remove)
                useFailed -> stringResource(R.string.error_use)
                inUse -> scanText(scanStatus)
                else -> null
            }
        }
        if (status != null) {
            Spacer(Modifier.height(8.dp))
            Text(status, style = MaterialTheme.typography.bodySmall, color = Light.copy(alpha = 0.85f))
        }
        Spacer(Modifier.height(16.dp))
        actions.forEach { action ->
            when (action) {
                SourceAction.USE -> MenuRow(
                    stringResource(if (profileName == null) R.string.source_use_guest else R.string.source_use),
                    {
                        last = SourceAction.CHANGE_FOLDER
                        // An earlier check must not hide a failure of this.
                        dropVerify()
                        onUse()
                    },
                    row(action),
                    enabled = !inUse,
                )
                SourceAction.CHANGE_FOLDER -> MenuRow(
                    stringResource(R.string.network_change_folder),
                    {
                        last = action
                        onChangeFolder()
                    },
                    row(action),
                )
                SourceAction.VERIFY -> MenuRow(
                    stringResource(R.string.source_verify),
                    {
                        last = action
                        runVerify()
                    },
                    row(action),
                )
                SourceAction.REMOVE -> MenuRow(
                    stringResource(R.string.remove),
                    {
                        last = action
                        dropVerify()
                        scope.launch { confirm = otherUsers() }
                    },
                    row(action),
                )
                SourceAction.OPEN -> MenuRow(
                    stringResource(R.string.open),
                    {
                        last = action
                        server?.let { onOpen?.invoke(it) }
                    },
                    row(action),
                )
            }
        }
    }
    // Also after "Use", whose row can no longer hold the focus.
    if (focused != null) InitialFocus(requesters.getValue(focused), key = inUse)

    confirm?.let { users ->
        fun cancel() {
            confirm = null
            runCatching { requesters.getValue(SourceAction.REMOVE).requestFocus() }
        }
        ConfirmDialog(
            title = stringResource(R.string.source_remove_title, name),
            body = removeBody(users, server, local != null),
            confirm = stringResource(R.string.remove),
            cancel = stringResource(R.string.cancel),
            onConfirm = {
                cancel()
                onRemove()
            },
            onCancel = ::cancel,
            destructive = true,
        )
    }
}

/** What removing does, and to whom. */
@Composable
private fun removeBody(users: List<String>, server: SmbServer?, local: Boolean): String {
    val names = joinNames(users, stringResource(R.string.source_names_and))
    return listOfNotNull(
        if (users.isEmpty()) null else pluralStringResource(R.plurals.source_remove_used_by, users.size, names),
        stringResource(R.string.source_remove_kept),
        server?.let { stringResource(R.string.source_remove_files) },
        if (local) stringResource(R.string.source_remove_files_drive) else null,
        // A guest login has no password to delete.
        server?.takeUnless { it.guest }?.let { stringResource(R.string.source_remove_password) },
    ).joinToString(" ")
}

/** Live state of the update of the source in use (same texts as the library status line). */
@Composable
internal fun scanText(status: ScanStatus): String? = when (status) {
    ScanStatus.Idle, is ScanStatus.Done -> null
    is ScanStatus.Scanning -> stringResource(R.string.library_scanning)
    is ScanStatus.Matching -> stringResource(R.string.status_matching, status.done, status.total)
    is ScanStatus.Offline -> stringResource(R.string.status_offline, stringResource(status.message))
}
