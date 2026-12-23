@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.explorer

import android.os.StatFs
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.local.LocalLister
import it.homecinema.tv.data.local.LocalVolume
import it.homecinema.tv.data.local.LocalVolumes
import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.data.local.VolumeChange
import it.homecinema.tv.data.local.VolumeEvents
import it.homecinema.tv.data.smb.FolderCap
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.detail.DetailLogic
import it.homecinema.tv.ui.player.PlayerTime
import it.homecinema.tv.ui.settings.UseFolderAction
import it.homecinema.tv.ui.settings.focusIndex
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** After the key press that opened the screen, as in `InitialFocus`. */
private const val FOCUS_DELAY_MS = 150L

private class Space(val free: Long, val total: Long)

private sealed interface Folder {
    data object Loading : Folder
    class Loaded(val listing: LocalListing) : Folder
    data object Failed : Folder
}

/** [folder] belongs to [nav]: a result is shown only for the location it was requested for. */
private class ShownFolder(val nav: LocalNav, val folder: Folder)

private val navSaver = listSaver<MutableState<LocalNav>, String>(
    save = { listOf(it.value.volume.orEmpty(), it.value.path) },
    restore = { mutableStateOf(LocalNav(it[0].ifEmpty { null }, it[1])) },
)

/**
 * The local library: first the permission, if it is missing, then the explorer. One screen with its own location
 * ([LocalNav]), kept while a video is played on top of it. Back goes up one level; at the list of volumes it falls
 * through to FilmApp.
 */
@Composable
fun LocalLibraryScreen(
    start: LocalNav,
    /** The source in use, of any type; null = none. */
    current: LibrarySource?,
    /** Null for the guest. */
    profileName: String?,
    saveFailed: Boolean,
    onUseFolder: (LocalSource) -> Unit,
    statusOf: (LocalVolume, RemoteEntry) -> FileStatus,
    /** [startOver]: from the beginning, whatever position was saved. */
    onPlay: (LocalVolume, RemoteEntry, startOver: Boolean) -> Unit,
    /** The storage can be read (again). */
    onReadable: () -> Unit,
    onLeave: () -> Unit,
) {
    val state = rememberStorageAccess()
    val navState = rememberSaveable(saver = navSaver) { mutableStateOf(start) }
    // The row to focus: the child we came back from, or the video that was played.
    val child = rememberSaveable { mutableStateOf<String?>(null) }

    if (!state.access.canRead) {
        LocalPermissionScreen(state.access == StorageAccess.BLOCKED, state.request, onLeave)
        return
    }
    // Again when more can be read, after the system's "all files" page.
    LaunchedEffect(state.access) { onReadable() }
    Explorer(
        nav = navState.value,
        focusChild = child.value,
        onNav = { nav, focus ->
            child.value = focus
            navState.value = nav
        },
        limited = state.access == StorageAccess.LIMITED,
        onAllFiles = state.requestAllFiles,
        current = current,
        profileName = profileName,
        saveFailed = saveFailed,
        onUseFolder = onUseFolder,
        statusOf = statusOf,
        onPlay = { volume, entry, startOver ->
            child.value = entry.name
            onPlay(volume, entry, startOver)
        },
    )
}

@Composable
private fun Explorer(
    nav: LocalNav,
    focusChild: String?,
    onNav: (LocalNav, String?) -> Unit,
    limited: Boolean,
    onAllFiles: () -> Unit,
    current: LibrarySource?,
    profileName: String?,
    saveFailed: Boolean,
    onUseFolder: (LocalSource) -> Unit,
    statusOf: (LocalVolume, RemoteEntry) -> FileStatus,
    onPlay: (LocalVolume, RemoteEntry, Boolean) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    // Bumped to read the volumes and the folder again.
    var generation by remember { mutableIntStateOf(0) }
    var volumes by remember { mutableStateOf<List<LocalVolume>?>(null) }
    // The volumes could not be read: not the same as there being none.
    var volumesFailed by remember { mutableStateOf(false) }
    // Read apart: a slow drive only goes without its bar.
    val space = remember { mutableStateMapOf<String, Space>() }
    var shown by remember { mutableStateOf<ShownFolder?>(null) }
    // Listings already seen: going back is instant. Dropped whenever the volumes are read again.
    val cache = remember { HashMap<LocalNav, Folder.Loaded>() }
    var confirmReplace by remember { mutableStateOf(false) }
    // The video whose resume card is open, and the row the focus returns to when it is closed.
    var asking by remember(nav) { mutableStateOf<RemoteEntry?>(null) }
    var asked by remember(nav) { mutableStateOf<String?>(null) }
    val askedFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val rowFocus = remember { FocusRequester() }
    val topFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    // The focused row of the volume list, kept while volumes come and go.
    // Not keyed on the location: the collector of volume changes below keeps the state it started with.
    var focusedVolume by remember { mutableStateOf<String?>(null) }

    // Counts the mounts and removals seen, so that a list of volumes read before the last one is not used.
    val events = remember { IntArray(1) }
    suspend fun readVolumes(): List<LocalVolume>? {
        while (true) {
            val seen = events[0]
            val mounted = timedRead { LocalVolumes(context).mounted() }?.getOrNull()
            if (seen == events[0]) return mounted
        }
    }

    // A drive may have been plugged in or pulled out while away.
    val location by rememberUpdatedState(nav)
    var resumed by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (resumed) generation++
        resumed = true
    }
    LaunchedEffect(generation, limited) {
        val mounted = readVolumes()
        volumesFailed = mounted == null
        if (mounted == null) return@LaunchedEffect
        cache.clear()
        volumes = mounted
        // The drive being browsed is gone: back to the list.
        if (!location.isVolumeList && mounted.none { it.key == location.volume }) onNav(LocalNav(), null)
        mounted.forEach { found -> launch { readSpace(found)?.let { space[found.key] = it } } }
    }

    // Drives plugged in or pulled out while the explorer is open. Only what they concern is read again.
    LaunchedEffect(Unit) {
        fun show(list: List<LocalVolume>) {
            focusedVolume = volumeFocus(volumes.orEmpty().map { it.key }, list.map { it.key }, focusedVolume)
            volumes = list
        }
        withContext(Dispatchers.Main.immediate) {
            VolumeEvents.changes(context).collect { change ->
                events[0]++
                cache.keys.removeAll { it.volume?.let(change::matches) == true }
                if (change.kind == VolumeChange.Kind.GONE) {
                    space.keys.removeAll { change.matches(it) }
                    volumes?.let { known -> show(known.filterNot { change.matches(it.key) }) }
                    if (location.volume?.let(change::matches) == true) {
                        confirmReplace = false
                        onNav(LocalNav(), null)
                    }
                } else {
                    // Apart: the next change must not wait for a slow drive.
                    launch {
                        val mounted = readVolumes() ?: return@launch
                        val known = volumes.orEmpty().associateBy { it.key }
                        volumesFailed = false
                        // The volumes already known stay the same objects: their folder is not listed again.
                        show(mounted.map { known[it.key] ?: it })
                        mounted.filter { it.key !in space }
                            .forEach { found -> launch { readSpace(found)?.let { space[found.key] = it } } }
                    }
                }
            }
        }
    }

    val volume = volumes?.firstOrNull { it.key == nav.volume }

    LaunchedEffect(nav, volumes) {
        val root = volume?.root ?: return@LaunchedEffect
        cache[nav]?.let {
            shown = ShownFolder(nav, it)
            return@LaunchedEffect
        }
        shown = ShownFolder(nav, Folder.Loading)
        val listing = timedRead { localListing(LocalLister(root).list(nav.path)) }?.getOrNull()
        val folder = if (listing == null) Folder.Failed else Folder.Loaded(listing)
        if (folder is Folder.Loaded) cache[nav] = folder
        shown = ShownFolder(nav, folder)
    }

    val folder = if (volumesFailed) Folder.Failed else shown?.takeIf { it.nav == nav }?.folder ?: Folder.Loading
    val names = when {
        folder is Folder.Failed -> emptyList()
        nav.isVolumeList -> volumes.orEmpty().map { it.key }
        folder is Folder.Loaded -> folder.listing.entries.map { it.name }
        else -> emptyList()
    }
    val target = focusIndex(names, focusedVolume?.takeIf { nav.isVolumeList } ?: focusChild)

    // Focus: the row we came back from, else the first one; nothing to list: the top button; error: "Try again".
    val ready = folder is Folder.Failed || if (nav.isVolumeList) volumes != null else folder !is Folder.Loading
    LaunchedEffect(nav, ready, folder, volumes.takeIf { nav.isVolumeList }) {
        if (!ready) return@LaunchedEffect
        // Local listings are almost instant: focus given during the key press may not be drawn.
        delay(FOCUS_DELAY_MS)
        withFrameNanos { }
        if (target != null) {
            listState.scrollToItem(target)
            withFrameNanos { }
            runCatching { rowFocus.requestFocus() }
        } else if (folder is Folder.Failed || (nav.isVolumeList && volumes.orEmpty().isEmpty())) {
            runCatching { retryFocus.requestFocus() }
        } else {
            runCatching { topFocus.requestFocus() }
        }
    }

    BackHandler(enabled = !nav.isVolumeList && !confirmReplace) {
        val up = nav.up()
        onNav(up.nav, up.previousChild)
    }

    val volumeTitle = volume?.let { volumeName(it.id, it.label) }.orEmpty()
    val crumbs = listOf(volumeTitle) + nav.segments
    val title = when {
        nav.isVolumeList -> stringResource(R.string.local_library)
        else -> nav.segments.lastOrNull() ?: volumeTitle
    }
    ScreenScaffold(
        title = title,
        titleMaxLines = 1,
        subtitle = {
            if (nav.isVolumeList) {
                SecondaryText(stringResource(R.string.local_choose_volume))
            } else {
                ExplorerSubtitle(crumbs, (folder as? Folder.Loaded)?.listing?.summary)
            }
        },
    ) {
        // A volume without a UUID could not be recognised again: it cannot be saved.
        val id = volume?.id
        val candidate = id?.let { LocalSource(it, volume.label, nav.path) }
        val action = useLocalFolderAction(current, candidate)
        if (!nav.isVolumeList) {
            if (folder is Folder.Loaded) {
                UseFolderButton(
                    action = action,
                    enabled = id != null,
                    onClick = {
                        when (action) {
                            UseFolderAction.SAVE -> candidate?.let(onUseFolder)
                            UseFolderAction.CONFIRM_REPLACE -> confirmReplace = true
                            UseFolderAction.NONE -> Unit
                        }
                    },
                    modifier = Modifier.focusRequester(topFocus),
                )
            } else {
                UseFolderButtonSlot()
            }
            val notes = listOfNotNull(
                if (volume != null && id == null) R.string.local_no_volume_id else null,
                if (saveFailed) R.string.error_save else null,
            )
            notes.forEach { note ->
                Text(
                    stringResource(note),
                    style = MaterialTheme.typography.bodySmall,
                    color = Light.copy(alpha = 0.85f),
                )
                Spacer(Modifier.height(12.dp))
            }
        }
        if (limited) {
            Text(
                stringResource(R.string.local_limited),
                style = MaterialTheme.typography.bodySmall,
                color = Light.copy(alpha = 0.85f),
            )
            Spacer(Modifier.height(8.dp))
            MenuRow(stringResource(R.string.local_allow_all_files), onAllFiles, leadingIcon = R.drawable.ic_folder)
            Spacer(Modifier.height(12.dp))
        }
        when {
            folder is Folder.Failed -> Column(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.local_read_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Light.copy(alpha = 0.85f),
                    maxLines = 3,
                )
                Spacer(Modifier.height(10.dp))
                MenuRow(
                    stringResource(R.string.explorer_retry),
                    { generation++ },
                    Modifier.focusRequester(retryFocus),
                )
            }
            nav.isVolumeList && volumes?.isEmpty() == true -> Column(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.local_no_volumes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Light.copy(alpha = 0.85f),
                    maxLines = 3,
                )
                Spacer(Modifier.height(10.dp))
                MenuRow(
                    stringResource(R.string.explorer_retry),
                    { generation++ },
                    Modifier.focusRequester(retryFocus),
                )
            }
            nav.isVolumeList -> LazyColumn(Modifier.fillMaxWidth(), state = listState) {
                itemsIndexed(volumes.orEmpty(), key = { _, it -> it.key }) { index, item ->
                    VolumeItem(
                        item,
                        space[item.key],
                        onClick = { onNav(nav.enter(item.key), null) },
                        modifier = (if (index == target) Modifier.focusRequester(rowFocus) else Modifier)
                            .onFocusChanged { if (it.hasFocus) focusedVolume = item.key },
                    )
                }
            }
            folder is Folder.Loading -> SecondaryText(stringResource(R.string.explorer_loading))
            folder is Folder.Loaded -> {
                val listing = folder.listing
                if (listing.entries.isEmpty()) {
                    Text(
                        stringResource(R.string.local_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Light.copy(alpha = 0.6f),
                    )
                }
                LazyColumn(Modifier.fillMaxWidth(), state = listState) {
                    itemsIndexed(listing.entries, key = { _, entry -> entry.name }) { index, entry ->
                        val status = volume?.takeIf { !entry.isFolder }?.let { statusOf(it, entry) }
                        var rowModifier: Modifier = Modifier
                        if (index == target) rowModifier = rowModifier.focusRequester(rowFocus)
                        if (entry.name == asked) rowModifier = rowModifier.focusRequester(askedFocus)
                        MenuRow(
                            label = entry.name,
                            leadingIcon = if (entry.isFolder) R.drawable.ic_folder else R.drawable.ic_play,
                            value = if (entry.isFolder) null else videoValue(status, entry.size),
                            onClick = {
                                if (entry.isFolder) {
                                    onNav(nav.enter(entry.name), null)
                                } else if (status != null && status.positionMs > 0) {
                                    asked = entry.name
                                    asking = entry
                                } else {
                                    volume?.let { onPlay(it, entry, false) }
                                }
                            },
                            modifier = rowModifier,
                        )
                    }
                    if (listing.capped) {
                        item {
                            SecondaryText(
                                pluralStringResource(R.plurals.local_capped, FolderCap.MAX, FolderCap.MAX),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    asking?.let { entry ->
        val drive = volume ?: return@let
        fun play(startOver: Boolean) {
            asking = null
            onPlay(drive, entry, startOver)
        }
        ResumeDialog(
            name = entry.name,
            status = statusOf(drive, entry),
            onResume = { play(false) },
            onStartOver = { play(true) },
            onDismiss = {
                asking = null
                runCatching { askedFocus.requestFocus() }
            },
        )
    }

    val replaced = folderPlace(current)
    if (confirmReplace && replaced != null) {
        fun cancel() {
            confirmReplace = false
            runCatching { topFocus.requestFocus() }
        }
        UseFolderDialog(
            folder = crumbs.joinToString(" › "),
            current = replaced,
            profileName = profileName,
            onConfirm = {
                confirmReplace = false
                val id = volume?.id
                if (id != null) onUseFolder(LocalSource(id, volume.label, nav.path))
            },
            onCancel = ::cancel,
        )
    }
}

/** "Resume from 42:10 · 8,4 GB", "Watched · 6,1 GB", or the size alone. */
@Composable
private fun videoValue(status: FileStatus?, size: Long): String? {
    val history = when {
        status == null -> null
        status.positionMs > 0 -> stringResource(R.string.local_resume_from, PlayerTime.format(status.positionMs))
        status.watched -> stringResource(R.string.detail_watched)
        else -> null
    }
    return listOfNotNull(history, DetailLogic.sizeText(size)).joinToString(" · ").ifEmpty { null }
}

private suspend fun readSpace(volume: LocalVolume): Space? =
    timedRead { StatFs(volume.root.path).let { Space(it.availableBytes, it.totalBytes) } }?.getOrNull()

@Composable
private fun VolumeItem(volume: LocalVolume, space: Space?, onClick: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val known = space?.takeIf { it.total > 0 }
    MenuRow(
        label = volumeName(volume.id, volume.label),
        onClick = onClick,
        modifier = modifier,
        leadingIcon = if (volume.removable) R.drawable.ic_usb else R.drawable.ic_storage,
        supporting = known?.let {
            stringResource(
                R.string.local_free_space,
                Formatter.formatShortFileSize(context, it.free),
                Formatter.formatShortFileSize(context, it.total),
            )
        },
        trailingContent = known?.let { { SpaceBar(1f - it.free.toFloat() / it.total) } },
    )
}

/** How full a volume is, in the colour of the row (dark on the focused one). */
@Composable
private fun SpaceBar(used: Float) {
    val color = LocalContentColor.current
    Box(Modifier.width(180.dp).height(4.dp).background(color.copy(alpha = 0.2f), CircleShape)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(used.coerceIn(0f, 1f)).background(color, CircleShape))
    }
}
