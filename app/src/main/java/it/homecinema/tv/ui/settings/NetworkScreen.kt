@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.SmbManager
import it.homecinema.tv.data.smb.SmbPaths
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.data.smb.smbLogDescription
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.WideTile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Verify {
    data object Idle : Verify
    data object Running : Verify
    data class Ok(val count: Int) : Verify
    data class Failed(@StringRes val message: Int) : Verify
}

private enum class Detail { NONE, FOLDER, CONFIRM_REMOVE }

/** Address to display: never the user name, which for a Microsoft account can be an email address. */
private fun displayUrl(server: SmbServer): String =
    "smb://" + listOf(server.host, server.share, server.folder.replace('\\', '/'))
        .filter { it.isNotEmpty() }.joinToString("/")

private fun displayName(server: SmbServer): String =
    server.folder.substringAfterLast('\\').ifEmpty { server.share }

/** Network overview: saved folder, automatically found PCs, manual add. */
@Composable
fun NetworkScreen(
    saved: SmbServer?,
    scanStatus: ScanStatus,
    prefillHost: String,
    onOpen: (SmbServer) -> Unit,
    onAdd: (host: String) -> Unit,
    onRemove: () -> Unit,
) {
    val scan = rememberHostScan()
    var detail by remember { mutableStateOf(Detail.NONE) }
    var verify by remember { mutableStateOf<Verify>(Verify.Idle) }
    val scope = rememberCoroutineScope()
    val firstFocus = remember { FocusRequester() }
    val detailFocus = remember { FocusRequester() }
    val manualFocus = remember { FocusRequester() }
    var enteringHost by remember { mutableStateOf(false) }

    BackHandler(enabled = detail != Detail.NONE) {
        detail = if (detail == Detail.CONFIRM_REMOVE) Detail.FOLDER else Detail.NONE
    }

    fun runVerify(server: SmbServer) {
        if (verify == Verify.Running) return
        verify = Verify.Running
        scope.launch {
            verify = try {
                // Start again from a new connection: this way the result is the true one.
                val count = withContext(Dispatchers.IO) {
                    SmbManager.reset()
                    SmbManager.list(server, server.folder).size
                }
                Log.i("FilmPerf", "smb verify ok: $count entries")
                Verify.Ok(count)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FilmPerf", "smb verify failed: ${smbLogDescription(e)}")
                Verify.Failed(smbErrorMessage(e, server.guest))
            }
        }
    }

    @Composable
    fun verifyText(): String? = when (val v = verify) {
        Verify.Idle -> null
        Verify.Running -> stringResource(R.string.verify_running)
        is Verify.Ok -> pluralStringResource(R.plurals.verify_ok, v.count, v.count)
        is Verify.Failed -> stringResource(v.message)
    }

    // Live scan status of the saved folder (same texts as the library status line).
    @Composable
    fun scanText(): String? = when (val s = scanStatus) {
        ScanStatus.Idle, is ScanStatus.Done -> null
        is ScanStatus.Scanning -> stringResource(R.string.library_scanning)
        is ScanStatus.Matching -> stringResource(R.string.status_matching, s.done, s.total)
        is ScanStatus.Offline -> stringResource(R.string.status_offline, stringResource(s.message))
    }

    if (saved != null && detail != Detail.NONE) {
        ScreenScaffold(displayName(saved)) {
            Text(displayUrl(saved), color = MaterialTheme.colorScheme.onBackground)
            (verifyText() ?: scanText())?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.onBackground)
            }
            Spacer(Modifier.height(16.dp))
            if (detail == Detail.CONFIRM_REMOVE) {
                Text(stringResource(R.string.remove_message), color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                MenuRow(stringResource(R.string.cancel), { detail = Detail.FOLDER }, Modifier.focusRequester(detailFocus))
                MenuRow(stringResource(R.string.remove_yes), {
                    detail = Detail.NONE
                    verify = Verify.Idle
                    onRemove()
                })
            } else {
                MenuRow(stringResource(R.string.open), { onOpen(saved) }, Modifier.focusRequester(detailFocus))
                MenuRow(stringResource(R.string.network_change_folder), { onAdd(saved.host) })
                MenuRow(stringResource(R.string.verify), { runVerify(saved) })
                MenuRow(stringResource(R.string.remove), { detail = Detail.CONFIRM_REMOVE })
            }
        }
        InitialFocus(detailFocus, key = detail)
        return
    }

    ScreenScaffold(stringResource(R.string.network)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { SectionTitle(R.string.network_saved) }
            item {
                if (saved != null) {
                    TileRow {
                        item {
                            WideTile(
                                title = displayName(saved),
                                subtitle = displayUrl(saved),
                                status = verifyText() ?: scanText(),
                                onClick = { detail = Detail.FOLDER },
                                modifier = Modifier.focusRequester(firstFocus),
                            )
                        }
                    }
                } else {
                    Text(stringResource(R.string.network_saved_empty), color = MaterialTheme.colorScheme.onBackground)
                }
            }
            item { SectionTitle(R.string.network_found) }
            item {
                val message = when {
                    scan.running -> R.string.discovery_running
                    scan.hosts.isEmpty() -> R.string.discovery_empty
                    else -> null
                }
                message?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.onBackground) }
                TileRow {
                    items(scan.hosts.size) { index ->
                        val host = scan.hosts[index]
                        WideTile(
                            title = host.name ?: host.address,
                            subtitle = if (host.name != null) host.address else null,
                            status = stringResource(R.string.host_smb_open),
                            onClick = { onAdd(host.address) },
                        )
                    }
                    if (!scan.running) {
                        item {
                            WideTile(
                                title = stringResource(R.string.discovery_again),
                                onClick = scan::rescan,
                            )
                        }
                    }
                }
            }
            item { SectionTitle(R.string.network_manual) }
            item {
                TileRow {
                    item {
                        WideTile(
                            title = stringResource(R.string.manual_title),
                            subtitle = stringResource(R.string.manual_subtitle),
                            onClick = { enteringHost = true },
                            modifier = Modifier
                                .focusRequester(manualFocus)
                                .then(if (saved == null) Modifier.focusRequester(firstFocus) else Modifier),
                        )
                    }
                }
            }
        }
    }
    InitialFocus(firstFocus, key = saved == null)

    if (enteringHost) {
        TextEntryDialog(
            label = stringResource(R.string.field_host),
            initial = prefillHost,
            secret = false,
            onConfirm = {
                val host = SmbPaths.host(it)
                enteringHost = false
                if (host.isNotEmpty()) onAdd(host) else runCatching { manualFocus.requestFocus() }
            },
            onDismiss = {
                enteringHost = false
                runCatching { manualFocus.requestFocus() }
            },
        )
    }
}

@Composable
private fun SectionTitle(@StringRes title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
    )
}

/** Row of tiles; the vertical padding leaves room for the scale-up on focus. */
@Composable
private fun TileRow(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    val restorer = remember { FocusRequester() }
    LazyRow(
        modifier = Modifier.focusRequester(restorer).focusRestorer(),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}
