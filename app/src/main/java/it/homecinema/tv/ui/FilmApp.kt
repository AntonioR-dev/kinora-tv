package it.homecinema.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import it.homecinema.tv.data.smb.SmbEntry
import it.homecinema.tv.data.smb.SmbManager
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.SmbStore
import it.homecinema.tv.library.LibraryGraph
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.tmdb.KeyCheck
import it.homecinema.tv.library.tmdb.KeySource
import it.homecinema.tv.library.sourceIdOf
import it.homecinema.tv.ui.browser.BrowserScreen
import it.homecinema.tv.ui.browser.VideoActionsScreen
import it.homecinema.tv.ui.catalog.CatalogMapper
import it.homecinema.tv.ui.catalog.CollectionGrouper
import it.homecinema.tv.ui.catalog.ContinueItem
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.detail.DetailLogic
import it.homecinema.tv.ui.detail.MovieDetailScreen
import it.homecinema.tv.ui.detail.ShowDetailScreen
import it.homecinema.tv.ui.home.HomeScreen
import it.homecinema.tv.ui.home.MenuAction
import it.homecinema.tv.ui.library.CollectionGridScreen
import it.homecinema.tv.ui.player.PlaybackInfo
import it.homecinema.tv.ui.player.PlayerEpisodes
import it.homecinema.tv.ui.player.PlayerScreen
import it.homecinema.tv.ui.player.SpeedTestScreen
import it.homecinema.tv.ui.settings.NetworkFormScreen
import it.homecinema.tv.ui.settings.NetworkPrefill
import it.homecinema.tv.ui.settings.NetworkScreen
import it.homecinema.tv.ui.settings.SettingsScreen
import it.homecinema.tv.ui.settings.TmdbKeyScreen
import it.homecinema.tv.user.UserGraph
import it.homecinema.tv.user.UserStateIndex
import it.homecinema.tv.user.UserStateRepository
import it.homecinema.tv.user.identity
import it.homecinema.tv.user.identityOf
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data object Network : Screen
    data object Tmdb : Screen
    data class NetworkForm(val host: String) : Screen
    data class Browser(val path: String) : Screen
    data class Video(val entry: SmbEntry) : Screen
    data class MovieDetail(val key: String) : Screen
    data class ShowDetail(val key: String) : Screen
    data class CollectionGrid(val collectionId: Int) : Screen

    /**
     * [ref] null: file opened from the folder browser, so the position is not saved. [info]: title and logo
     * for the player controls; null from the folder browser (the file name is shown). The stack is plain
     * in-memory state and the saved key only uses the path: no Parcelable.
     */
    data class Playback(
        val entry: SmbEntry,
        val ref: MediaRef? = null,
        val startMs: Long = 0L,
        val info: PlaybackInfo? = null,
    ) : Screen
    data class SpeedTest(val entry: SmbEntry) : Screen
}

/** Key of a screen's saved state (rememberSaveable) in the [androidx.compose.runtime.saveable.SaveableStateHolder]. */
private fun screenKeyOf(screen: Screen): String = when (screen) {
    Screen.Home -> "home"
    Screen.Settings -> "settings"
    Screen.Network -> "network"
    Screen.Tmdb -> "tmdb"
    is Screen.NetworkForm -> "networkForm:${screen.host}"
    is Screen.Browser -> "browser:${screen.path}"
    is Screen.Video -> "video:${screen.entry.path}"
    is Screen.MovieDetail -> "movie:${screen.key}"
    is Screen.ShowDetail -> "show:${screen.key}"
    is Screen.CollectionGrid -> "collection:${screen.collectionId}"
    is Screen.Playback -> "playback:${screen.entry.path}"
    is Screen.SpeedTest -> "speedtest:${screen.entry.path}"
}

/**
 * Navigation: a stack of screens, "Back" pops the last one. Only the top screen is composed; the
 * `rememberSaveable` state of each one is kept in the [rememberSaveableStateHolder] while it stays in the
 * stack, so on return (e.g. from the detail page to Home) section, scroll position and the focused card are restored.
 */
@Composable
fun FilmApp(prefill: NetworkPrefill) {
    val context = LocalContext.current.applicationContext
    val store = remember { SmbStore(context) }
    var server by remember { mutableStateOf<SmbServer?>(null) }
    var loaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    val holder = rememberSaveableStateHolder()
    val repo = remember { LibraryGraph.repository(context) }
    val keys = remember { LibraryGraph.tmdbKeys(context) }
    val userRepo = remember { UserGraph.repository(context).also { it.start() } }
    val lib by repo.library.collectAsState()
    val scanStatus by repo.status.collectAsState()
    val tmdb by repo.tmdb.collectAsState()
    val user by userRepo.state.collectAsState()
    val movies = remember(lib) { CatalogMapper.movies(lib) }

    LaunchedEffect(Unit) {
        server = runCatching { store.load() }.getOrNull()
        loaded = true
        // The stored TMDb key must be known before the first matching, or the whole library would be marked NO_KEY.
        keys.load()
        // Only on the first start: after an activity recreation the repository already holds the outcome of the last matching.
        if (!repo.isStarted) {
            repo.setTmdbAvailability(
                if (keys.state.value.source == KeySource.NONE) TmdbAvailability.NO_KEY else TmdbAvailability.AVAILABLE,
            )
        }
        // Publish the saved library right away, then refresh (if there is a folder).
        repo.start(server)
    }

    fun open(screen: Screen) {
        stack.add(screen)
    }

    /** Pops the top screen and its saved state (unless the same key is still lower in the stack). */
    fun pop() {
        if (stack.size <= 1) return
        val removed = stack.removeAt(stack.lastIndex)
        val key = screenKeyOf(removed)
        if (stack.none { screenKeyOf(it) == key }) holder.removeState(key)
    }

    /** Replaces the top screen (switching to another episode): Back from the new one returns to the show's detail page. */
    fun replaceTop(screen: Screen) {
        val removed = stack.removeAt(stack.lastIndex)
        stack.add(screen)
        val key = screenKeyOf(removed)
        if (stack.none { screenKeyOf(it) == key }) holder.removeState(key)
    }

    fun play(file: FileRef, ref: MediaRef?, startMs: Long, info: PlaybackInfo?) {
        open(Screen.Playback(entryOf(file), ref = ref, startMs = startMs, info = info))
    }

    // Composed BEFORE the content: the screens' handlers (side panels, Home) registered afterwards
    // take precedence and close the panels first.
    BackHandler(enabled = stack.size > 1) { pop() }

    val screen = stack.last()
    holder.SaveableStateProvider(screenKeyOf(screen)) {
        when (screen) {
            Screen.Home -> {
                val model = remember(lib, user) { CatalogMapper.home(lib, user, System.currentTimeMillis()) }
                val shows = remember(lib) { CatalogMapper.shows(lib) }
                HomeScreen(
                    model = model,
                    movies = movies,
                    shows = shows,
                    status = scanStatus,
                    tmdb = tmdb,
                    hasFolder = server != null,
                    onOpen = { item ->
                        open(
                            if (item.type == MediaType.MOVIE) Screen.MovieDetail(item.key) else Screen.ShowDetail(item.key),
                        )
                    },
                    onOpenCollection = { open(Screen.CollectionGrid(it)) },
                    onResume = { c -> resume(c, lib, user, ::open, ::play) },
                    onMenuAction = { action ->
                        when (action) {
                            MenuAction.REFRESH -> server?.let { repo.refresh(it, force = true) }
                            MenuAction.NETWORK -> open(Screen.Network)
                            MenuAction.SETTINGS -> open(Screen.Settings)
                            MenuAction.PROFILE, MenuAction.ABOUT -> Unit // in F7
                        }
                    },
                )
            }
            is Screen.MovieDetail -> {
                val model = remember(lib, user, screen.key) { CatalogMapper.movieDetail(lib, screen.key, user) }
                MovieDetailScreen(
                    model = model,
                    onPlay = { file, startMs -> play(file, model?.ref, startMs, model?.let(PlaybackInfo::movie)) },
                    onToggleFavorite = { model?.let { userRepo.toggleFavorite(it.ref) } },
                    onSetWatched = { watched -> model?.let { userRepo.setWatched(listOf(it.ref), watched) } },
                    onClearProgress = { model?.let { clearProgress(userRepo, it.ref) } },
                )
            }
            is Screen.ShowDetail -> {
                val model = remember(lib, user, screen.key) { CatalogMapper.showDetail(lib, screen.key, user) }
                ShowDetailScreen(
                    model = model,
                    onPlayEpisode = { ep, startMs ->
                        play(ep.file, ep.ref, startMs, model?.let { PlaybackInfo.episode(it.item, ep) })
                    },
                    onToggleFavorite = { model?.let { userRepo.toggleFavorite(it.ref) } },
                    onSetWatched = { refs, watched -> userRepo.setWatched(refs, watched) },
                )
            }
            is Screen.CollectionGrid -> {
                val entry = remember(movies, screen.collectionId) {
                    CollectionGrouper.group(movies)
                        .filterIsInstance<GridEntry.Collection>()
                        .firstOrNull { it.ref.id == screen.collectionId }
                }
                if (entry != null) {
                    CollectionGridScreen(entry = entry, onOpen = { open(Screen.MovieDetail(it.key)) })
                } else {
                    // Collection gone (library changed): go back, outside the composition.
                    LaunchedEffect(screen) { if (stack.lastOrNull() == screen) pop() }
                }
            }
            Screen.Settings -> SettingsScreen(
                onNetwork = { open(Screen.Network) },
                onTmdb = { open(Screen.Tmdb) },
                tmdb = tmdb,
            )
            Screen.Tmdb -> TmdbKeyScreen(
                keys = keys,
                workScope = scope,
                onKeySaved = { check ->
                    repo.setTmdbAvailability(if (check == KeyCheck.VALID) TmdbAvailability.AVAILABLE else TmdbAvailability.UNREACHABLE)
                    repo.rematch()
                },
                onKeyRemoved = {
                    val none = keys.state.value.source == KeySource.NONE
                    repo.setTmdbAvailability(if (none) TmdbAvailability.NO_KEY else TmdbAvailability.AVAILABLE)
                    // The build key (test builds only) took over: match what the removed key left unmatched.
                    if (!none) repo.rematch()
                },
                onVerified = { check ->
                    when (check) {
                        KeyCheck.VALID -> repo.setTmdbAvailability(TmdbAvailability.AVAILABLE)
                        KeyCheck.INVALID -> repo.setTmdbAvailability(TmdbAvailability.INVALID_KEY)
                        KeyCheck.UNREACHABLE -> Unit
                    }
                },
            )
            Screen.Network -> if (loaded) {
                NetworkScreen(
                    saved = server,
                    onOpen = { open(Screen.Browser(it.folder)) },
                    onAdd = { open(Screen.NetworkForm(it)) },
                    onRemove = {
                        server = null
                        repo.clear()
                        scope.launch {
                            store.clear()
                            // Off the main thread: reset() may wait for a connection in progress.
                            withContext(Dispatchers.IO) { SmbManager.reset() }
                        }
                    },
                )
            }
            is Screen.NetworkForm -> NetworkFormScreen(
                store = store,
                saved = server,
                prefill = prefill,
                initialHost = screen.host,
                // Once the folder is saved, return to the overview, where its tile appears.
                onConnected = { connected ->
                    val previous = server
                    server = connected
                    // Different folder (the different sourceId resets the library in the merger) or reconnection after an
                    // error: refresh. Same folder and everything fine: nothing to do.
                    if (previous == null || sourceIdOf(previous) != sourceIdOf(connected) ||
                        repo.status.value is ScanStatus.Offline
                    ) {
                        repo.refresh(connected)
                    }
                    pop()
                },
            )
            is Screen.Browser -> server?.let { current ->
                BrowserScreen(
                    server = current,
                    path = screen.path,
                    onFolder = { open(Screen.Browser(it)) },
                    onVideo = { open(Screen.Video(it)) },
                )
            }
            is Screen.Video -> VideoActionsScreen(
                name = screen.entry.name,
                onPlay = { open(Screen.Playback(screen.entry)) },
                onSpeedTest = { open(Screen.SpeedTest(screen.entry)) },
            )
            is Screen.Playback -> server?.let {
                val ref = screen.ref
                // Show: episodes for the "Episodes" tab and for "Next episode". Recomputed on every
                // progress save (watched, percentages): it is only a data transformation.
                val show = remember(lib, user, ref?.itemKey) {
                    ref?.takeIf { it.type == UserMediaType.EPISODE }
                        ?.let { CatalogMapper.showDetail(lib, it.itemKey, user) }
                }
                val episodes = remember(show, ref) {
                    if (show != null && ref != null) {
                        PlayerEpisodes.of(show.seasons, ref, show.item.backdropSmallUrl ?: show.item.backdropUrl)
                    } else {
                        null
                    }
                }
                PlayerScreen(
                    server = it,
                    path = screen.entry.path,
                    fileSize = screen.entry.size,
                    startPositionMs = screen.startMs,
                    onProgress = ref?.let { r -> { pos, dur -> userRepo.reportPosition(r, pos, dur) } },
                    savedTracks = ref?.let { r -> user.tracks[r.itemKey] },
                    onTracksChosen = ref?.let { r -> { choice -> userRepo.setTracks(r.itemKey, choice) } },
                    info = screen.info,
                    episodes = episodes,
                    onPlayEpisode = show?.let { s ->
                        { ep ->
                            replaceTop(
                                Screen.Playback(entryOf(ep.file), ep.ref, DetailLogic.episodeStartMs(ep), PlaybackInfo.episode(s.item, ep)),
                            )
                        }
                    },
                )
            }
            is Screen.SpeedTest -> server?.let {
                SpeedTestScreen(it, screen.entry.path, screen.entry.size)
            }
        }
    }
}

/**
 * "Continue watching": resumes the progress entry's file from the saved position, with title and logo
 * taken from the same detail page. Without a file (no longer in the library) it opens the detail page.
 */
private fun resume(
    c: ContinueItem,
    lib: Library?,
    user: UserState,
    open: (Screen) -> Unit,
    play: (FileRef, MediaRef?, Long, PlaybackInfo?) -> Unit,
) {
    val target: Pair<FileRef, PlaybackInfo>? = when (c.ref.type) {
        // First file of the movie, as on the detail page.
        UserMediaType.MOVIE -> CatalogMapper.movieDetail(lib, c.itemKey, user)?.let { detail ->
            detail.files.firstOrNull()?.let { it to PlaybackInfo.movie(detail) }
        }
        // Same file choice as the detail page (for the same episode, the largest).
        UserMediaType.EPISODE -> CatalogMapper.showDetail(lib, c.itemKey, user)?.let { detail ->
            detail.seasons.asSequence().flatMap { it.episodes }
                .firstOrNull { it.ref.mediaKey == c.ref.mediaKey }
                ?.let { ep -> ep.file to PlaybackInfo.episode(detail.item, ep) }
        }
        UserMediaType.SHOW -> null
    }
    if (target != null) {
        play(target.first, c.ref, UserStateIndex(user).progress(c.ref)?.positionMs ?: 0L, target.second)
    } else {
        open(if (c.ref.type == UserMediaType.MOVIE) Screen.MovieDetail(c.itemKey) else Screen.ShowDetail(c.itemKey))
    }
}

/**
 * "Remove progress": progress may be saved under an old key (found through the tmdbId fallback):
 * remove every entry with the reference's key or with the same TMDb identity,
 * otherwise an older one would reappear in place of the removed one.
 */
private fun clearProgress(userRepo: UserStateRepository, ref: MediaRef) {
    val id = identityOf(ref)
    userRepo.state.value.progress
        .filter { (key, p) -> key == ref.mediaKey || (id != null && p.identity() == id) }
        .keys
        .forEach(userRepo::clearProgress)
}

/** Rebuilds the SMB entry of a library file (the Video/Play screen uses SmbEntry). */
private fun entryOf(file: FileRef) = SmbEntry(
    name = file.path.substringAfterLast('\\').substringAfterLast('/'),
    path = file.path,
    isFolder = false,
    size = file.size,
    modifiedMs = file.modifiedMs,
)
