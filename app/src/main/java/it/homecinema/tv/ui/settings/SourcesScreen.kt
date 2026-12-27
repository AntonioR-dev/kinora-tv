package it.homecinema.tv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import it.homecinema.tv.R
import it.homecinema.tv.source.SavedSource
import it.homecinema.tv.source.ServerType
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.components.SectionHeader
import it.homecinema.tv.ui.explorer.localName
import it.homecinema.tv.ui.explorer.volumeName
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.delay

/** After the key press that opened the screen, as in `InitialFocus`. */
private const val FOCUS_DELAY_MS = 150L

/**
 * Settings > Library > Source: every saved source, with a check on the one in use, and "Add local folder" and
 * "Add network folder", "Add Plex" and "Add Jellyfin".
 * [profileName] null = the guest, who cannot add an account.
 */
@Composable
fun SourcesScreen(
    sources: List<SavedSource>,
    currentId: String?,
    profileName: String?,
    onSource: (String) -> Unit,
    onAddLocal: () -> Unit,
    onAddNetwork: () -> Unit,
    onAddPlex: () -> Unit,
    onAddJellyfin: () -> Unit,
) {
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val target = sourceListFocus(sources.map { it.id }, opened, currentId)

    ScreenScaffold(
        title = stringResource(R.string.source_title),
        subtitle = {
            SecondaryText(
                if (profileName == null) {
                    stringResource(R.string.source_for_guest)
                } else {
                    stringResource(R.string.source_for_profile, profileName)
                },
            )
        },
    ) {
        LazyColumn(Modifier.fillMaxWidth(), state = listState) {
            if (sources.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.source_saved)) }
            }
            itemsIndexed(sources, key = { _, source -> source.id }) { index, source ->
                val server = source.server
                val local = source.local
                val remote = source.remote
                MenuRow(
                    label = server?.let(::folderName) ?: local?.let { localName(it) }
                        ?: remote?.let(::serverTitle) ?: source.type,
                    supporting = server?.let(::sourcePath)
                        ?: local?.let { localFolderPath(volumeName(it.volumeId, it.volumeLabel), it.folder) }
                        ?: remote?.let { serverLine(it.type, it.sectionNames) }
                        ?: stringResource(R.string.source_unsupported),
                    leadingIcon = when {
                        local != null -> R.drawable.ic_folder
                        remote != null -> R.drawable.ic_server
                        else -> R.drawable.ic_network
                    },
                    trailingContent = if (source.id == currentId) {
                        { Icon(painterResource(R.drawable.ic_check), contentDescription = null, Modifier.size(20.dp)) }
                    } else {
                        null
                    },
                    onClick = {
                        opened = source.id
                        onSource(source.id)
                    },
                    modifier = if (index == target) Modifier.focusRequester(focus) else Modifier,
                )
            }
            if (sources.isNotEmpty()) {
                item {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .height(1.dp)
                            .background(Light.copy(alpha = 0.12f)),
                    )
                }
            }
            item {
                MenuRow(
                    label = stringResource(R.string.source_add_local),
                    leadingIcon = R.drawable.ic_folder,
                    onClick = {
                        opened = ADD_LOCAL
                        onAddLocal()
                    },
                    modifier = if (target == sources.size) Modifier.focusRequester(focus) else Modifier,
                )
            }
            item {
                MenuRow(
                    label = stringResource(R.string.source_add_network),
                    leadingIcon = R.drawable.ic_network,
                    onClick = {
                        opened = ADD_SOURCE
                        onAddNetwork()
                    },
                    modifier = if (target == sources.size + 1) Modifier.focusRequester(focus) else Modifier,
                )
            }
            item {
                MenuRow(
                    label = stringResource(R.string.source_add_plex),
                    supporting = if (profileName == null) stringResource(R.string.source_add_plex_guest) else null,
                    leadingIcon = R.drawable.ic_server,
                    enabled = profileName != null,
                    onClick = {
                        opened = addServerRow(ServerType.PLEX)
                        onAddPlex()
                    },
                    modifier = if (target == sources.size + 2) Modifier.focusRequester(focus) else Modifier,
                )
            }
            item {
                MenuRow(
                    label = stringResource(R.string.source_add_jellyfin),
                    supporting = if (profileName == null) stringResource(R.string.source_add_plex_guest) else null,
                    leadingIcon = R.drawable.ic_server,
                    enabled = profileName != null,
                    onClick = {
                        opened = addServerRow(ServerType.JELLYFIN)
                        onAddJellyfin()
                    },
                    modifier = if (target == sources.size + 3) Modifier.focusRequester(focus) else Modifier,
                )
            }
        }
    }
    LaunchedEffect(sources.map { it.id }) {
        withFrameNanos { }
        delay(FOCUS_DELAY_MS)
        // The row may be out of view: items before it are the header and, for the "Add" rows, the divider.
        val item = when {
            sources.isEmpty() -> target
            target < sources.size -> target + 1
            else -> target + 2
        }
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == item }) listState.scrollToItem(item)
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
}
