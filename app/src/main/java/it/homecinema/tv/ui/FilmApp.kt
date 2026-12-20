package it.homecinema.tv.ui

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import it.homecinema.tv.data.smb.SmbBrowser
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
import it.homecinema.tv.library.tmdb.MetadataLanguage
import it.homecinema.tv.library.sourceIdOf
import it.homecinema.tv.profile.Active
import it.homecinema.tv.profile.GuestMode
import it.homecinema.tv.profile.ProfileGraph
import it.homecinema.tv.ui.browser.BrowserScreen
import it.homecinema.tv.ui.settings.AudioLanguageScreen
import it.homecinema.tv.ui.settings.AudioSubtitlesScreen
import it.homecinema.tv.ui.settings.SubtitleLanguageScreen
import it.homecinema.tv.ui.settings.ExternalDatabasesScreen
import it.homecinema.tv.ui.settings.LanguagePrefs
import it.homecinema.tv.ui.settings.LanguageScreen
import it.homecinema.tv.ui.settings.LibraryScreen
import it.homecinema.tv.ui.settings.PlaybackSettingsScreen
import it.homecinema.tv.ui.settings.MetadataLanguageScreen
import it.homecinema.tv.ui.browser.VideoActionsScreen
import it.homecinema.tv.ui.catalog.CatalogMapper
import it.homecinema.tv.ui.catalog.CollectionGrouper
import it.homecinema.tv.ui.catalog.ContinueItem
import it.homecinema.tv.ui.catalog.FormatStrings
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.detail.DetailLogic
import it.homecinema.tv.ui.detail.MovieDetailScreen
import it.homecinema.tv.ui.detail.ShowDetailScreen
import it.homecinema.tv.ui.home.HomeScreen
import it.homecinema.tv.ui.home.MenuAction
import it.homecinema.tv.ui.library.CollectionGridScreen
import it.homecinema.tv.segments.SegmentQuery
import it.homecinema.tv.ui.player.PlaybackInfo
import it.homecinema.tv.ui.player.PlayerEpisodes
import it.homecinema.tv.ui.player.PlayerScreen
import it.homecinema.tv.ui.player.SpeedTestScreen
import it.homecinema.tv.ui.profile.ProfileCreator
import it.homecinema.tv.ui.profile.ProfileEditor
import it.homecinema.tv.ui.profile.ProfileGate
import it.homecinema.tv.ui.profile.ProfilesScreen
import it.homecinema.tv.ui.profile.key
import it.homecinema.tv.ui.settings.LoginFields
import it.homecinema.tv.ui.settings.NetworkExplorerScreen
import it.homecinema.tv.ui.settings.NetworkLoginScreen
import it.homecinema.tv.ui.settings.NetworkPrefill
import it.homecinema.tv.ui.settings.NetworkScreen
import it.homecinema.tv.ui.settings.needsRescan
import it.homecinema.tv.ui.settings.SmbLogin
import it.homecinema.tv.ui.settings.SettingsScreen
import it.homecinema.tv.ui.settings.SubtitlesScreen
import it.homecinema.tv.ui.settings.TheIntroDbScreen
import it.homecinema.tv.ui.settings.TmdbKeyScreen
import it.homecinema.tv.user.UserStateIndex
import it.homecinema.tv.user.UserStateRepository
import it.homecinema.tv.user.identity
import it.homecinema.tv.user.identityOf
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Screen {
    data object Home : Screen
    data object Profiles : Screen
    data object ProfileCreate : Screen
    /** Always the profile in use: the only one that can be edited. */
    data object ProfileEdit : Screen
    data object Settings : Screen
    data object Network : Screen
    data object ExternalDatabases : Screen
    data object TheIntroDb : Screen
    data object Tmdb : Screen
    data object Language : Screen
    data object AudioSubtitles : Screen
    data object AudioLanguage : Screen
    data object SubtitleLanguage : Screen
    data object Subtitles : Screen
    data object LibrarySettings : Screen
    data object PlaybackSettings : Screen
    data object MetadataLanguage : Screen
    data class NetworkLogin(val host: String) : Screen
    data class NetworkExplorer(val host: String) : Screen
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
    Screen.Profiles -> "profiles"
    Screen.ProfileCreate -> "profileCreate"
    Screen.ProfileEdit -> "profileEdit"
    Screen.Settings -> "settings"
    Screen.Network -> "network"
    Screen.ExternalDatabases -> "externalDatabases"
    Screen.TheIntroDb -> "theIntroDb"
    Screen.Tmdb -> "tmdb"
    Screen.Language -> "language"
    Screen.AudioSubtitles -> "audioSubtitles"
    Screen.AudioLanguage -> "audioLanguage"
    Screen.SubtitleLanguage -> "subtitleLanguage"
    Screen.Subtitles -> "subtitles"
    Screen.LibrarySettings -> "librarySettings"
    Screen.PlaybackSettings -> "playbackSettings"
    Screen.MetadataLanguage -> "metadataLanguage"
    is Screen.NetworkLogin -> "networkLogin:${screen.host}"
    is Screen.NetworkExplorer -> "networkExplorer:${screen.host}"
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
    // The key and the metadata language have been read: the library can be started.
    var ready by remember { mutableStateOf(false) }
    // A profile switch is in progress (it may end with a recreation).
    var switching by remember { mutableStateOf(false) }
    // Sign-in values and the explorer's connection live here (not saveable: they hold the password): they
    // outlive the sign-in screen while the explorer is on top and are dropped when the sign-in is left.
    var loginFields by remember { mutableStateOf<LoginFields?>(null) }
    var signedIn by remember { mutableStateOf<SmbLogin?>(null) }
    var browser by remember { mutableStateOf<SmbBrowser?>(null) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val session = remember { ProfileGraph.session(context) }
    val sessionRepo by session.userRepo.collectAsState()
    val active by session.active.collectAsState()
    val epoch by session.epoch.collectAsState()
    val registry by session.profiles.collectAsState()
    // Everything about navigation belongs to one access of one profile: after a switch nothing of the previous
    // one (screens, section, focused cards, scroll, catalog view) is left.
    val navKey = "${active?.key}#$epoch"
    // After a language change the activity is recreated: come back to Settings instead of Home.
    val stack = remember(navKey) {
        mutableStateListOf<Screen>(Screen.Home).also { if (LanguagePrefs.consumeReopenSettings()) it.add(Screen.Settings) }
    }
    val holder = key(navKey) { rememberSaveableStateHolder() }
    val repo = remember { LibraryGraph.repository(context) }
    val keys = remember { LibraryGraph.tmdbKeys(context) }
    val metaLanguage = remember { LibraryGraph.metadataLanguage(context) }
    val fmt = rememberFormatStrings()
    val lib by repo.library.collectAsState()
    val scanStatus by repo.status.collectAsState()
    val tmdb by repo.tmdb.collectAsState()
    val movies = remember(lib) { CatalogMapper.movies(lib) }

    LaunchedEffect(Unit) {
        server = runCatching { store.load() }.getOrNull()
        loaded = true
        // The stored TMDb key must be known before the first matching, or the whole library would be marked NO_KEY.
        keys.load()
        // The saved metadata language (and the one-time migration) must be known for Settings, with or without a folder.
        metaLanguage.load()
        // Only on the first start: after an activity recreation the repository already holds the outcome of the last matching.
        if (!repo.isStarted) {
            repo.setTmdbAvailability(
                if (keys.state.value.source == KeySource.NONE) TmdbAvailability.NO_KEY else TmdbAvailability.AVAILABLE,
            )
        }
        ready = true
    }

    // Only once a profile is chosen, so that the first refresh uses its language.
    val selected = sessionRepo != null && !switching
    LaunchedEffect(ready, selected) {
        // Publish the saved library right away, then refresh (if there is a folder).
        if (ready && selected) repo.start(server)
    }

    /** Switches to [target]; the activity is recreated if its interface language differs. */
    fun pick(target: Active) {
        if (switching) return
        switching = true
        scope.launch {
            val outcome = session.select(target)
            // Before any recreation, which cancels this scope. Not started yet: start() reads the new language.
            if (outcome.metadataChanged && repo.isStarted) repo.rematch(cancelRunning = true)
            if (outcome.needsRecreate && activity != null) {
                activity.recreate()
            } else {
                // Same interface language: only the default locale may differ ("System" or an explicit choice).
                activity?.let { LanguagePrefs.applyDefaultLocale(it, Resources.getSystem().configuration.locales.get(0)) }
                switching = false
            }
        }
    }

    // The deletion of the profile in use: it outlives the screen that asked for it, which it closes.
    var deleting by remember { mutableStateOf(false) }
    var deleteFailed by remember { mutableStateOf(false) }

    fun deleteProfile() {
        if (deleting || switching) return
        deleting = true
        deleteFailed = false
        scope.launch {
            val outcome = try {
                session.deleteActive()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                deleteFailed = true // nothing was changed: the dialog says so
                null
            }
            deleting = false
            if (outcome == null || activity == null) return@launch
            if (outcome.needsRecreate) {
                switching = true
                activity.recreate()
            } else {
                LanguagePrefs.applyDefaultLocale(activity, Resources.getSystem().configuration.locales.get(0))
            }
        }
    }

    fun open(screen: Screen) {
        stack.add(screen)
    }

    /** Closes the explorer's connection off the main thread (closing may wait on the socket). */
    fun closeBrowser() {
        val b = browser ?: return
        browser = null
        scope.launch(Dispatchers.IO) { b.close() }
    }

    /** Pops the top screen and its saved state (unless the same key is still lower in the stack). */
    fun pop() {
        if (stack.size <= 1) return
        val removed = stack.removeAt(stack.lastIndex)
        if (removed is Screen.NetworkLogin) {
            closeBrowser()
            loginFields = null
            signedIn = null
        }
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

    fun startLogin(host: String) {
        loginFields = LoginFields.forHost(host, server)
        signedIn = null
        open(Screen.NetworkLogin(host))
    }

    /**
     * The folder picked in the explorer becomes the library folder: saved, the shared session reset so the player and
     * the scan use the new credentials, rescan if the source changed (or the last scan failed), and back to the overview.
     */
    fun useFolder(chosen: SmbServer) {
        // A double OK must not pop more than the explorer and the sign-in.
        if (saving || stack.lastOrNull() !is Screen.NetworkExplorer) return
        saving = true
        saveFailed = false
        val previous = server
        scope.launch {
            try {
                store.save(chosen)
            } catch (e: CancellationException) {
                saving = false
                throw e
            } catch (e: Exception) {
                // Nothing was changed: stay in the explorer and say so.
                saving = false
                saveFailed = true
                return@launch
            }
            server = chosen
            closeBrowser()
            // Off the main thread: reset() may wait for a connection in progress.
            withContext(Dispatchers.IO) { SmbManager.reset() }
            saving = false
            if (needsRescan(
                    previous,
                    chosen,
                    sourceChanged = previous != null && sourceIdOf(previous) != sourceIdOf(chosen),
                    busyOrOffline = repo.status.value.let {
                        it is ScanStatus.Scanning || it is ScanStatus.Matching || it is ScanStatus.Offline
                    },
                )
            ) {
                repo.refresh(chosen)
            }
            // Explorer and sign-in off the stack (if the user has not already left): the overview shows the tile.
            if (stack.lastOrNull() is Screen.NetworkExplorer) {
                pop()
                pop()
            }
        }
    }

    fun play(file: FileRef, ref: MediaRef?, startMs: Long, info: PlaybackInfo?) {
        open(Screen.Playback(entryOf(file), ref = ref, startMs = startMs, info = info))
    }

    // Composed BEFORE the content: the screens' handlers (side panels, Home) registered afterwards
    // take precedence and close the panels first.
    BackHandler(enabled = stack.size > 1) { pop() }

    // Nobody selected: the profile picker. The app is composed only with a profile's state, so no change
    // can be made without it.
    val userRepo = sessionRepo
    // During a switch the content stays on screen but takes no input: it must not write to the new profile.
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { switching }) {
        if (userRepo == null) {
            ProfileGate(session, onPick = ::pick)
            return@Box
        }
        val who = active ?: return@Box
        key(navKey) {
            // Inside the key: outside it, the first frame after a switch would still hold the previous profile's state.
            val user by userRepo.state.collectAsState()
            val screen = stack.last()
            holder.SaveableStateProvider(screenKeyOf(screen)) {
                when (screen) {
                    Screen.Home -> {
                        val model = remember(lib, user, fmt) { CatalogMapper.home(lib, user, System.currentTimeMillis(), fmt) }
                        val shows = remember(lib) { CatalogMapper.shows(lib) }
                        val favShows = remember(shows, user) { CatalogMapper.favoriteShowKeys(shows, user) }
                        HomeScreen(
                            active = who,
                            profiles = registry.profiles,
                            onSwitchProfile = ::pick,
                            onAddProfile = { open(Screen.ProfileCreate) },
                            onProfileSettings = { open(Screen.Profiles) },
                            model = model,
                            movies = movies,
                            shows = shows,
                            favoriteShowKeys = favShows,
                            status = scanStatus,
                            tmdb = tmdb,
                            hasFolder = server != null,
                            onOpen = { item ->
                                open(
                                    if (item.type == MediaType.MOVIE) Screen.MovieDetail(item.key) else Screen.ShowDetail(item.key),
                                )
                            },
                            onOpenCollection = { open(Screen.CollectionGrid(it)) },
                            onResume = { c -> resume(c, lib, user, fmt, ::open, ::play) },
                            onMenuAction = { action ->
                                when (action) {
                                    MenuAction.REFRESH -> server?.let { repo.refresh(it, force = true) }
                                    MenuAction.NETWORK -> open(Screen.Network)
                                    MenuAction.SETTINGS -> open(Screen.Settings)
                                    // The profile entry opens the switcher inside Home.
                                    MenuAction.PROFILE, MenuAction.ABOUT -> Unit // About: in F7
                                }
                            },
                        )
                    }
                    Screen.Profiles -> ProfilesScreen(
                        profile = (who as? Active.User)?.let { u -> registry.profiles.firstOrNull { it.id == u.profile.id } ?: u.profile },
                        profiles = registry.profiles,
                        onEdit = { open(Screen.ProfileEdit) },
                        onSwitch = { pick(Active.User(it)) },
                        onAdd = { open(Screen.ProfileCreate) },
                        deleteFailed = deleteFailed,
                        onDelete = ::deleteProfile,
                        onDeleteDismiss = { deleteFailed = false },
                    )
                    Screen.ProfileEdit -> (who as? Active.User)?.let { user ->
                        ProfileEditor(
                            session = session,
                            profile = user.profile,
                            onSaved = ::pop,
                            onCancel = ::pop,
                            deleteFailed = deleteFailed,
                            onDelete = ::deleteProfile,
                            onDeleteDismiss = { deleteFailed = false },
                        )
                    }
                    Screen.ProfileCreate -> ProfileCreator(
                        session = session,
                        onCreated = { pick(Active.User(it)) },
                        onCancel = ::pop,
                    )
                    is Screen.MovieDetail -> {
                        val model = remember(lib, user, screen.key) { CatalogMapper.movieDetail(lib, screen.key, user) }
                        MovieDetailScreen(
                            model = model,
                            onPlay = { file, startMs -> play(file, model?.ref, startMs, model?.let { PlaybackInfo.movie(it, fmt) }) },
                            onToggleFavorite = { model?.let { userRepo.toggleFavorite(it.ref) } },
                            onSetWatched = { watched -> model?.let { userRepo.setWatched(listOf(it.ref), watched) } },
                            onClearProgress = { model?.let { clearProgress(userRepo, it.ref) } },
                        )
                    }
                    is Screen.ShowDetail -> {
                        val model = remember(lib, user, screen.key, fmt) { CatalogMapper.showDetail(lib, screen.key, user, fmt) }
                        ShowDetailScreen(
                            model = model,
                            onPlayEpisode = { ep, startMs ->
                                play(ep.file, ep.ref, startMs, model?.let { PlaybackInfo.episode(it.item, ep, fmt) })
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
                        profile = (who as? Active.User)?.let { u -> registry.profiles.firstOrNull { it.id == u.profile.id } ?: u.profile },
                        hasFolder = server != null,
                        status = scanStatus,
                        lastScanMs = lib?.lastScanMs,
                        onProfiles = { open(Screen.Profiles) },
                        onAudioSubtitles = { open(Screen.AudioSubtitles) },
                        onPlayback = { open(Screen.PlaybackSettings) },
                        onLanguage = { open(Screen.Language) },
                        onLibrary = { open(Screen.LibrarySettings) },
                    )
                    Screen.LibrarySettings -> {
                        val shows = remember(lib) { CatalogMapper.shows(lib) }
                        LibraryScreen(
                            serverName = server?.host,
                            status = scanStatus,
                            lastScanMs = lib?.lastScanMs,
                            movies = movies.size,
                            shows = shows.size,
                            onUpdate = { server?.let { repo.refresh(it, force = true) } },
                            onNetwork = { open(Screen.Network) },
                            onExternal = { open(Screen.ExternalDatabases) },
                        )
                    }
                    Screen.PlaybackSettings -> PlaybackSettingsScreen()
                    Screen.ExternalDatabases -> ExternalDatabasesScreen(
                        onTmdb = { open(Screen.Tmdb) },
                        onTheIntroDb = { open(Screen.TheIntroDb) },
                        tmdb = tmdb,
                    )
                    Screen.TheIntroDb -> TheIntroDbScreen()
                    Screen.AudioSubtitles -> AudioSubtitlesScreen(
                        onAudioLanguage = { open(Screen.AudioLanguage) },
                        onSubtitleLanguage = { open(Screen.SubtitleLanguage) },
                        onStyle = { open(Screen.Subtitles) },
                    )
                    Screen.AudioLanguage -> AudioLanguageScreen(onDone = ::pop)
                    Screen.SubtitleLanguage -> SubtitleLanguageScreen(onDone = ::pop)
                    Screen.Subtitles -> SubtitlesScreen()
                    Screen.Language -> LanguageScreen(
                        onChosen = { value ->
                            // The guest cannot change it (nothing is saved).
                            if (GuestMode.active || value == LanguagePrefs.get(context)) {
                                pop()
                            } else {
                                scope.launch {
                                    // "Same as the interface" metadata follow the interface language: if the change moves
                                    // the effective metadata language, they are downloaded again (a single rematch). The
                                    // effective language is computed from the saved UI choice, so it is already the new one
                                    // here; no need to wait for the activity to be recreated.
                                    val before = metaLanguage.effective()
                                    LanguagePrefs.save(context, value)
                                    if (metaLanguage.choice.value == MetadataLanguage.SYSTEM && metaLanguage.effective() != before) {
                                        repo.rematch(cancelRunning = true)
                                    }
                                    // Without an activity nothing is recreated: do not leave the flag set for a later start.
                                    activity?.let {
                                        LanguagePrefs.requestReopenSettings()
                                        it.recreate()
                                    }
                                }
                            }
                        },
                    )
                    Screen.MetadataLanguage -> MetadataLanguageScreen(
                        setting = metaLanguage,
                        onChosen = { value ->
                            scope.launch {
                                // A real change re-fetches all the metadata (rematch: the "Metadata x/y" status line); never on a repeat pick.
                                // It replaces a rematch already running, which would finish with the old language.
                                if (!GuestMode.active && metaLanguage.set(value)) repo.rematch(cancelRunning = true)
                                if (stack.lastOrNull() == Screen.MetadataLanguage) pop()
                            }
                        },
                    )
                    Screen.Tmdb -> TmdbKeyScreen(
                        keys = keys,
                        workScope = scope,
                        metaLanguage = metaLanguage,
                        onMetaLanguage = { open(Screen.MetadataLanguage) },
                        metaLanguageLocked = who == Active.Guest,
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
                            scanStatus = scanStatus,
                            prefillHost = prefill.host,
                            onOpen = { open(Screen.Browser(it.folder)) },
                            onAdd = ::startLogin,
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
                    is Screen.NetworkLogin -> loginFields?.let { fields ->
                        NetworkLoginScreen(
                            fields = fields,
                            saved = server,
                            // One connection at a time: the previous one is closed before a new one is made.
                            newBrowser = {
                                closeBrowser()
                                SmbBrowser().also { browser = it }
                            },
                            onSignedIn = {
                                signedIn = it
                                open(Screen.NetworkExplorer(fields.host))
                            },
                        )
                    }
                    is Screen.NetworkExplorer -> {
                        val fields = loginFields
                        val login = signedIn
                        val connection = browser
                        if (fields != null && login != null && connection != null) {
                            NetworkExplorerScreen(
                                fields = fields,
                                login = login,
                                browser = connection,
                                saved = server,
                                saveFailed = saveFailed,
                                onUseFolder = ::useFolder,
                            )
                        }
                    }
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
                        val show = remember(lib, user, ref?.itemKey, fmt) {
                            ref?.takeIf { it.type == UserMediaType.EPISODE }
                                ?.let { CatalogMapper.showDetail(lib, it.itemKey, user, fmt) }
                        }
                        val episodes = remember(show, ref) {
                            if (show != null && ref != null) {
                                PlayerEpisodes.of(show.seasons, ref, show.item.backdropSmallUrl ?: show.item.backdropUrl)
                            } else {
                                null
                            }
                        }
                        // For the "Original" audio preference; unknown for files from the Browser.
                        val originalLanguage = remember(lib, ref?.itemKey) {
                            ref?.let { r ->
                                if (r.type == UserMediaType.MOVIE) {
                                    lib?.movies?.firstOrNull { m -> m.key == r.itemKey }?.meta?.originalLanguage
                                } else {
                                    lib?.shows?.firstOrNull { s -> s.key == r.itemKey }?.meta?.originalLanguage
                                }
                            }
                        }
                        PlayerScreen(
                            server = it,
                            originalLanguage = originalLanguage,
                            path = screen.entry.path,
                            fileSize = screen.entry.size,
                            startPositionMs = screen.startMs,
                            onProgress = ref?.let { r -> { pos, dur -> userRepo.reportPosition(r, pos, dur) } },
                            savedTracks = ref?.let { r -> user.tracks[r.itemKey] },
                            onTracksChosen = ref?.let { r -> { choice -> userRepo.setTracks(r.itemKey, choice) } },
                            info = screen.info,
                            episodes = episodes,
                            segmentQuery = ref?.let { r -> SegmentQuery.of(r) },
                            onPlayEpisode = show?.let { s ->
                                { ep ->
                                    replaceTop(
                                        Screen.Playback(entryOf(ep.file), ep.ref, DetailLogic.episodeStartMs(ep), PlaybackInfo.episode(s.item, ep, fmt)),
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
    }
    // Composed only while switching, so it is registered after (and wins over) every handler of the content.
    if (switching) BackHandler {}
}

/**
 * "Continue watching": resumes the progress entry's file from the saved position, with title and logo
 * taken from the same detail page. Without a file (no longer in the library) it opens the detail page.
 */
private fun resume(
    c: ContinueItem,
    lib: Library?,
    user: UserState,
    fmt: FormatStrings,
    open: (Screen) -> Unit,
    play: (FileRef, MediaRef?, Long, PlaybackInfo?) -> Unit,
) {
    val target: Pair<FileRef, PlaybackInfo>? = when (c.ref.type) {
        // First file of the movie, as on the detail page.
        UserMediaType.MOVIE -> CatalogMapper.movieDetail(lib, c.itemKey, user)?.let { detail ->
            detail.files.firstOrNull()?.let { it to PlaybackInfo.movie(detail, fmt) }
        }
        // Same file choice as the detail page (for the same episode, the largest).
        UserMediaType.EPISODE -> CatalogMapper.showDetail(lib, c.itemKey, user, fmt)?.let { detail ->
            detail.seasons.asSequence().flatMap { it.episodes }
                .firstOrNull { it.ref.mediaKey == c.ref.mediaKey }
                ?.let { ep -> ep.file to PlaybackInfo.episode(detail.item, ep, fmt) }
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
