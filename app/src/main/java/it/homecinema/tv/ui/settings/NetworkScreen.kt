@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.SmbPaths
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.source.SavedSource
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.WideTile
import kotlinx.coroutines.delay

/** Positions of the saved folders and of the manual add in the screen's list, titles included. */
private const val FOCUS_DELAY_MS = 150L
private const val FOLDERS_ROW = 1
private const val MANUAL_ROW = 5

/** Network overview: the saved network folders, automatically found PCs, manual add. */
@Composable
fun NetworkScreen(
    /** Every saved source; those this version cannot read are only listed under Library > Source. */
    saved: List<SavedSource>,
    currentId: String?,
    scanStatus: ScanStatus,
    prefillHost: String,
    onSource: (String) -> Unit,
    onAdd: (host: String) -> Unit,
) {
    val scan = rememberHostScan()
    val folders = saved.filter { it.server != null }
    // The tile that was opened: Back returns to it.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val focused = folders.firstOrNull { it.id == opened }?.id ?: folders.firstOrNull()?.id
    val firstFocus = remember { FocusRequester() }
    val manualFocus = remember { FocusRequester() }
    var enteringHost by remember { mutableStateOf(false) }
    val columnState = rememberLazyListState()
    val foldersState = rememberLazyListState()
    val hostsState = rememberLazyListState()

    ScreenScaffold(stringResource(R.string.network)) {
        LazyColumn(state = columnState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { SectionTitle(R.string.network_saved) }
            item {
                if (folders.isNotEmpty()) {
                    TileRow(foldersState) {
                        items(folders.size, key = { folders[it].id }) { index ->
                            val source = folders[index]
                            val server = source.server ?: return@items
                            WideTile(
                                title = folderName(server),
                                subtitle = sourcePath(server),
                                status = if (source.id == currentId) scanText(scanStatus) else null,
                                onClick = {
                                    opened = source.id
                                    onSource(source.id)
                                },
                                modifier = if (source.id == focused) Modifier.focusRequester(firstFocus) else Modifier,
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
                TileRow(hostsState) {
                    items(scan.hosts.size, key = { scan.hosts[it].address }) { index ->
                        val host = scan.hosts[index]
                        WideTile(
                            title = host.name?.text ?: host.address,
                            subtitle = if (host.name != null) host.address else null,
                            status = stringResource(R.string.host_smb_open),
                            onClick = { onAdd(host.address) },
                        )
                    }
                    if (!scan.running) {
                        item(key = "again") {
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
                                .then(if (folders.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier),
                        )
                    }
                }
            }
        }
    }
    // A computer added to an empty row would land left of "Search again", out of sight. Focus does not move.
    val noHosts = scan.hosts.isEmpty()
    LaunchedEffect(noHosts) {
        if (!noHosts) hostsState.scrollToItem(0)
    }
    LaunchedEffect(folders.map { it.id }) {
        withFrameNanos { }
        // The target may be out of view: bring its row, then its tile, on screen before focusing it.
        val row = if (folders.isEmpty()) MANUAL_ROW else FOLDERS_ROW
        if (columnState.layoutInfo.visibleItemsInfo.none { it.index == row }) columnState.scrollToItem(row)
        val tile = folders.indexOfFirst { it.id == focused }
        if (tile >= 0) {
            withFrameNanos { }
            if (foldersState.layoutInfo.visibleItemsInfo.none { it.index == tile }) foldersState.scrollToItem(tile)
        }
        // After the key press that opened the screen, as in `InitialFocus`.
        delay(FOCUS_DELAY_MS)
        runCatching { firstFocus.requestFocus() }
    }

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
private fun TileRow(
    state: LazyListState = rememberLazyListState(),
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val restorer = remember { FocusRequester() }
    LazyRow(
        state = state,
        modifier = Modifier.focusRequester(restorer).focusRestorer(),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}
