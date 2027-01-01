package it.homecinema.tv.ui

import android.content.Context
import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import it.homecinema.tv.R
import it.homecinema.tv.data.local.LocalLister
import it.homecinema.tv.data.local.LocalVolume
import it.homecinema.tv.data.local.LocalVolumes
import it.homecinema.tv.data.local.VolumeChange
import it.homecinema.tv.data.local.VolumeEvents
import it.homecinema.tv.data.local.currentStorageAccess
import it.homecinema.tv.data.server.PlayFailure
import it.homecinema.tv.data.server.refsToMark
import it.homecinema.tv.data.smb.SmbBrowser
import it.homecinema.tv.data.smb.SmbEntry
import it.homecinema.tv.data.smb.SmbManager
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.LibraryGraph
import it.homecinema.tv.library.TitleId
import it.homecinema.tv.library.TitleRefresh
import it.homecinema.tv.library.TitleResult
import it.homecinema.tv.library.TitleType
import it.homecinema.tv.library.model.ownYear
import it.homecinema.tv.library.survivingKey
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.tmdb.KeyCheck
import it.homecinema.tv.library.tmdb.KeySource
import it.homecinema.tv.library.tmdb.MetadataLanguage
import it.homecinema.tv.profile.Active
import it.homecinema.tv.profile.GuestMode
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.profile.ProfileGraph
import it.homecinema.tv.source.CurrentSource
import it.homecinema.tv.data.jellyfin.JellyfinAccountKey
import it.homecinema.tv.source.JellyfinMediaAccess
import it.homecinema.tv.source.JellyfinSignInSaver
import it.homecinema.tv.source.JellyfinSource
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.ServerPrepared
import it.homecinema.tv.source.ServerSource
import it.homecinema.tv.source.ServerType
import it.homecinema.tv.source.SmbSource
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.PlayableMedia
import it.homecinema.tv.source.PlexMediaAccess
import it.homecinema.tv.source.SourceGraph
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.source.SwitchAction
import it.homecinema.tv.source.driveMissing
import it.homecinema.tv.source.refreshesLibrary
import it.homecinema.tv.source.removes
import it.homecinema.tv.source.mediaKeyOf
import it.homecinema.tv.source.switchAction
import it.homecinema.tv.ui.browser.BrowserScreen
import it.homecinema.tv.ui.explorer.ServerPlayDialog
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
import it.homecinema.tv.ui.catalog.hiddenRows
import it.homecinema.tv.ui.catalog.keysLeftOutOf
import it.homecinema.tv.ui.catalog.visibleTo
import it.homecinema.tv.user.matchedId
import it.homecinema.tv.ui.settings.HiddenTitlesScreen
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.Formats
import it.homecinema.tv.ui.catalog.SeasonUi
import it.homecinema.tv.ui.catalog.CollectionGrouper
import it.homecinema.tv.ui.catalog.ContinueItem
import it.homecinema.tv.ui.catalog.FormatStrings
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.detail.DetailLogic
import it.homecinema.tv.ui.detail.FixMetadataUi
import it.homecinema.tv.ui.detail.MetadataRefreshUi
import it.homecinema.tv.ui.detail.MovieDetailScreen
import it.homecinema.tv.ui.detail.ShowDetailScreen
import it.homecinema.tv.ui.explorer.DriveNeededDialog
import it.homecinema.tv.ui.explorer.DriveRemovedScreen
import it.homecinema.tv.ui.explorer.LibraryHit
import it.homecinema.tv.ui.explorer.LocalLibraryScreen
import it.homecinema.tv.ui.explorer.LocalNav
import it.homecinema.tv.ui.explorer.NextFile
import it.homecinema.tv.ui.explorer.ServerLostScreen
import it.homecinema.tv.ui.explorer.fileStatus
import it.homecinema.tv.ui.explorer.libraryRefs
import it.homecinema.tv.ui.explorer.nextEpisodeFile
import it.homecinema.tv.ui.explorer.timedRead
import it.homecinema.tv.ui.explorer.folderPlace
import it.homecinema.tv.ui.explorer.libraryHit
import it.homecinema.tv.ui.explorer.sourceName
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
import it.homecinema.tv.ui.settings.LoginStart
import it.homecinema.tv.ui.settings.dropsSession
import it.homecinema.tv.ui.settings.loginStart
import it.homecinema.tv.ui.settings.NetworkExplorerScreen
import it.homecinema.tv.ui.settings.NetworkLoginScreen
import it.homecinema.tv.ui.settings.NetworkPrefill
import it.homecinema.tv.ui.settings.NetworkScreen
import it.homecinema.tv.ui.settings.SmbLogin
import it.homecinema.tv.ui.settings.SettingsScreen
import it.homecinema.tv.ui.settings.SourceDetailScreen
import it.homecinema.tv.ui.settings.JellyfinAddressScreen
import it.homecinema.tv.ui.settings.JellyfinLibrariesScreen
import it.homecinema.tv.ui.settings.JellyfinNotToldScreen
import it.homecinema.tv.ui.settings.JellyfinSignInScreen
import it.homecinema.tv.ui.settings.PlexReportPrefs
import it.homecinema.tv.ui.settings.jellyfinName
import it.homecinema.tv.ui.settings.PlexSignInSaver
import it.homecinema.tv.ui.settings.PlexSignInScreen
import it.homecinema.tv.ui.settings.PlexLibrariesScreen
import it.homecinema.tv.ui.settings.PlexSignedIn
import it.homecinema.tv.ui.settings.SourcesScreen
import it.homecinema.tv.ui.settings.plexReporting
import it.homecinema.tv.ui.settings.serverTexts
import it.homecinema.tv.ui.settings.sharesAccount
import it.homecinema.tv.ui.settings.SubtitlesScreen
import it.homecinema.tv.ui.settings.TheIntroDbScreen
import it.homecinema.tv.ui.settings.TmdbKeyScreen
import it.homecinema.tv.user.UserStateIndex
import it.homecinema.tv.user.UserStateRepository
import it.homecinema.tv.user.identity
import it.homecinema.tv.user.identityOf
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import it.homecinema.tv.update.UpdateStatus
import it.homecinema.tv.update.UpdateGraph
import it.homecinema.tv.ui.settings.UpdateInfoScreen
import it.homecinema.tv.ui.settings.PrivacyScreen
import it.homecinema.tv.ui.settings.LicenseTextScreen
import it.homecinema.tv.ui.settings.CreditsScreen
import it.homecinema.tv.ui.settings.AboutScreen
import it.homecinema.tv.BuildConfig
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import it.homecinema.tv.data.jellyfin.jellyfinItemIds
import it.homecinema.tv.data.server.ResumeRequest
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerResume
import it.homecinema.tv.data.server.resumeByTitle
import it.homecinema.tv.data.server.withOneRetry
import it.homecinema.tv.data.server.clearedAtMs
import it.homecinema.tv.data.server.kinoraAtMs
import it.homecinema.tv.data.server.unchangedSince
import it.homecinema.tv.data.server.withServer
import it.homecinema.tv.data.plex.plexRatingKeys
import it.homecinema.tv.source.ServerPositionAccess
import it.homecinema.tv.source.positionIds
import it.homecinema.tv.source.serverIdsOf

/** How long after Home is ready the automatic update check starts. */
private const val AUTOMATIC_CHECK_DELAY_MS = 30_000L

/** How long a season stays on screen before the server is asked for its positions. */
private const val SEASON_READ_DELAY_MS = 300L

/** How long Home stays on screen before the server is asked what there is to resume. */
private const val RESUME_READ_DELAY_MS = 500L

private sealed interface Screen {
    data object Home : Screen
    data object About : Screen
    data object UpdateInfo : Screen
    data object Credits : Screen
    /** The licence text of the credit [id]. */
    data class LicenseText(val id: String) : Screen
    data object Privacy : Screen
    data object Profiles : Screen
    data object ProfileCreate : Screen
    /** Always the profile in use: the only one that can be edited. */
    data object ProfileEdit : Screen
    data object Settings : Screen
    data object Network : Screen
    data object Sources : Screen
    /** The local library explorer (or the permission for it), opened at [folder] of [volume]; null = the volumes. */
    data class LocalLibrary(val volume: String? = null, val folder: String = "") : Screen
    /** One saved source; [fromNetwork]: reached from the Network screen, which also offers to open the folder. */
    data class SourceDetail(val id: String, val fromNetwork: Boolean) : Screen
    data object ExternalDatabases : Screen
    data object TheIntroDb : Screen
    data object Tmdb : Screen
    data object Language : Screen
    data object AudioSubtitles : Screen
    data object AudioLanguage : Screen
    data object SubtitleLanguage : Screen
    data object Subtitles : Screen
    data object LibrarySettings : Screen
    data object HiddenTitles : Screen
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
     * [ref] null: file opened from the folder browser, so the position is not saved, or a local file
     * outside the library, saved under [fileKey]. [info]: title and logo
     * for the player controls; null from the folder browser (the file name is shown). The stack is plain
     * in-memory state and the saved key only uses the source id and the path: no Parcelable.
     */
    data class Playback(
        val source: LibrarySource,
        val entry: SmbEntry,
        val ref: MediaRef? = null,
        val startMs: Long = 0L,
        val info: PlaybackInfo? = null,
        /** History key of a local file outside the library ([ref] is null then). Holds the path. */
        val fileKey: String? = null,
        /** "Restart" or "Play from start": the beginning, whatever position a server has. */
        val fromStart: Boolean = false,
    ) : Screen
    data class SpeedTest(val entry: SmbEntry) : Screen
    /** Adding a Plex source, or signing in again to [sourceId]. Holds nothing of the sign-in. */
    data class PlexSignIn(val sourceId: String? = null) : Screen

    /** The libraries a saved Plex source reads. */
    data class PlexLibraries(val sourceId: String) : Screen

    /** Adding a Jellyfin source, or signing in again to [sourceId]. */
    data class JellyfinSignIn(val sourceId: String? = null) : Screen

    /** The libraries a saved Jellyfin source reads. */
    data class JellyfinLibraries(val sourceId: String) : Screen

    /** The new address of the server of a saved Jellyfin source. */
    data class JellyfinAddress(val sourceId: String) : Screen

    /** A removed source's server did not answer the logout. Its name is not saved with the navigation state. */
    class JellyfinNotTold(val serverName: String) : Screen {
        override fun toString() = "JellyfinNotTold"
    }
    /** Where the player was when its server stopped answering; [savedMs] null = no position was saved. */
    data class ServerLost(val savedMs: Long?) : Screen
    /** Where the player was when its drive was taken out; [savedMs] null = no position was saved. */
    data class DriveRemoved(val savedMs: Long?) : Screen
}

/** The key that now holds the title [key], if a refresh merged it into another one. */
private fun mergedKey(state: TitleRefresh?, key: String): String? =
    ((state as? TitleRefresh.Finished)?.result as? TitleResult.Done)?.key?.takeIf { it != key }

/** Key of a screen's saved state (rememberSaveable) in the [androidx.compose.runtime.saveable.SaveableStateHolder]. */
private fun screenKeyOf(screen: Screen): String = when (screen) {
    Screen.Home -> "home"
    Screen.About -> "about"
    Screen.UpdateInfo -> "updateInfo"
    Screen.Credits -> "credits"
    is Screen.LicenseText -> "license:${screen.id}"
    Screen.Privacy -> "privacy"
    Screen.Profiles -> "profiles"
    Screen.ProfileCreate -> "profileCreate"
    Screen.ProfileEdit -> "profileEdit"
    Screen.Settings -> "settings"
    Screen.Network -> "network"
    Screen.Sources -> "sources"
    is Screen.LocalLibrary -> "local:${screen.volume.orEmpty()}:${screen.folder}"
    is Screen.SourceDetail -> "source:${screen.id}"
    Screen.ExternalDatabases -> "externalDatabases"
    Screen.TheIntroDb -> "theIntroDb"
    Screen.Tmdb -> "tmdb"
    Screen.Language -> "language"
    Screen.AudioSubtitles -> "audioSubtitles"
    Screen.AudioLanguage -> "audioLanguage"
    Screen.SubtitleLanguage -> "subtitleLanguage"
    Screen.Subtitles -> "subtitles"
    Screen.LibrarySettings -> "librarySettings"
    Screen.HiddenTitles -> "hiddenTitles"
    Screen.PlaybackSettings -> "playbackSettings"
    Screen.MetadataLanguage -> "metadataLanguage"
    is Screen.NetworkLogin -> "networkLogin:${screen.host}"
    is Screen.NetworkExplorer -> "networkExplorer:${screen.host}"
    is Screen.Browser -> "browser:${screen.path}"
    is Screen.Video -> "video:${screen.entry.path}"
    is Screen.MovieDetail -> "movie:${screen.key}"
    is Screen.ShowDetail -> "show:${screen.key}"
    is Screen.CollectionGrid -> "collection:${screen.collectionId}"
    is Screen.Playback -> "playback:${mediaKeyOf(screen.source, screen.entry.path)}"
    is Screen.SpeedTest -> "speedtest:${screen.entry.path}"
    is Screen.PlexSignIn -> "plexSignIn:${screen.sourceId.orEmpty()}"
    is Screen.PlexLibraries -> "plexLibraries:${screen.sourceId}"
    is Screen.JellyfinSignIn -> "jellyfinSignIn:${screen.sourceId.orEmpty()}"
    is Screen.JellyfinLibraries -> "jellyfinLibraries:${screen.sourceId}"
    is Screen.JellyfinAddress -> "jellyfinAddress:${screen.sourceId}"
    is Screen.JellyfinNotTold -> "jellyfinNotTold"
    is Screen.ServerLost -> "serverLost"
    is Screen.DriveRemoved -> "driveRemoved"
}

/** Where the source [sourceId], on a server of [type], is signed in to again. */
private fun signInScreen(type: ServerType, sourceId: String): Screen? = when (type) {
    ServerType.PLEX -> Screen.PlexSignIn(sourceId)
    ServerType.JELLYFIN -> Screen.JellyfinSignIn(sourceId)
}

/** Where the libraries read by the source [sourceId], on a server of [type], are chosen. */
private fun librariesScreen(type: ServerType, sourceId: String): Screen? = when (type) {
    ServerType.PLEX -> Screen.PlexLibraries(sourceId)
    ServerType.JELLYFIN -> Screen.JellyfinLibraries(sourceId)
}

/**
 * Navigation: a stack of screens, "Back" pops the last one. Only the top screen is composed; the
 * `rememberSaveable` state of each one is kept in the [rememberSaveableStateHolder] while it stays in the
 * stack, so on return (e.g. from the detail page to Home) section, scroll position and the focused card are restored.
 */
@Composable
fun FilmApp(prefill: NetworkPrefill) {
    val context = LocalContext.current.applicationContext
    val sources = remember { SourceGraph.repository(context) }
    // The folder of who is using the app; null also while the source registry could not be read.
    val currentSource by sources.current.collectAsState()
    val source = (currentSource as? CurrentSource.Known)?.source
    // Null also when the source in use is not a network folder.
    val server = (source as? SmbSource)?.server
    val currentId = source?.id
    val savedSources by sources.saved.collectAsState()
    var loaded by remember { mutableStateOf(false) }
    // The key and the metadata language have been read: the library can be started.
    var ready by remember { mutableStateOf(false) }
    // A profile switch is in progress (it may end with a recreation).
    var switching by remember { mutableStateOf(false) }
    // Sign-in values and the explorer's connection live here (not saveable: they hold the password): they
    // outlive the sign-in screen while the explorer is on top and are dropped when the sign-in is left.
    var loginFields by remember { mutableStateOf<LoginFields?>(null) }
    var signedIn by remember { mutableStateOf<SmbLogin?>(null) }
    // The saved folder whose login the sign-in starts from; it holds the password, like the two above.
    var loginSaved by remember { mutableStateOf<SmbServer?>(null) }
    var openingLogin by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf<SmbBrowser?>(null) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var plexSaveFailed by remember { mutableStateOf(false) }
    var librariesSaveFailed by remember { mutableStateOf(false) }
    var jellyfinSaveFailed by remember { mutableStateOf(false) }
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
    // The source whose removal, or use, failed: only its page says so.
    var removeFailedId by remember(navKey) { mutableStateOf<String?>(null) }
    var useFailedId by remember(navKey) { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf(false) }
    val repo = remember { LibraryGraph.repository(context) }
    val backends = remember { LibraryGraph.sourceBackends(context) }
    val keys = remember { LibraryGraph.tmdbKeys(context) }
    val metaLanguage = remember { LibraryGraph.metadataLanguage(context) }
    val fmt = rememberFormatStrings()
    val lib by repo.library.collectAsState()
    val scanStatus by repo.status.collectAsState()
    val tmdb by repo.tmdb.collectAsState()
    val titleRefresh by repo.titleRefresh.collectAsState()
    val titleSearch = remember { LibraryGraph.titleSearch(context) }
    // The page where a change to its title was last asked, and the page that replaced it, to start on "…".
    var changedOn by remember { mutableStateOf<String?>(null) }
    var startOnOptions by remember { mutableStateOf<String?>(null) }
    // The history of the chosen profile follows the matches of its own library: at its load and at every change.
    LaunchedEffect(sessionRepo, source?.id, switching) {
        val history = sessionRepo ?: return@LaunchedEffect
        val sourceId = source?.id
        if (sourceId == null || switching) return@LaunchedEffect
        // One after the other: an older library is never applied last.
        repo.library.collect { library ->
            if (library?.sourceId == sourceId) withContext(Dispatchers.Default) { history.align(library) }
        }
    }

    LaunchedEffect(Unit) {
        sources.resolve()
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
        // Publish the folder's saved library right away, then refresh. Nothing to do if it is already active.
        if (ready && selected) {
            // Unknown (the registry could not be read) is not "no folder": the library is left as it is.
            (sources.resolve() as? CurrentSource.Known)?.let { repo.activate(it.source) }
        }
    }

    val updates = remember { UpdateGraph.checker(context) }
    val update by updates.state.collectAsState()
    val availableVersion = (update.status as? UpdateStatus.Available)?.version
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // The automatic check: once Kinora is in front with someone chosen, late enough not to compete with the
    // library, and never while a video plays. Whether it is due is up to the checker.
    LaunchedEffect(navKey, ready, selected) {
        if (!ready || !selected) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            delay(AUTOMATIC_CHECK_DELAY_MS)
            snapshotFlow { stack.lastOrNull() }.first { it !is Screen.Playback && it !is Screen.SpeedTest }
            updates.checkAutomatically(releaseBuild = BuildConfig.BUILD_TYPE == "release")
        }
    }

    // Drives plugged in or pulled out: the library of the source in use is read again, or its scan stopped. The
    // player and the explorer listen for themselves.
    LaunchedEffect(Unit) {
        VolumeEvents.changes(context).collect { change ->
            repo.activeSource?.takeIf { refreshesLibrary(change, it, repo.status.value) }
                ?.let { repo.refresh(it, restart = true, mounted = change.kind == VolumeChange.Kind.MOUNTED) }
        }
    }

    /** Switches to [target]; the activity is recreated if its interface language differs. */
    fun pick(target: Active) {
        if (switching) return
        switching = true
        scope.launch {
            val outcome = session.select(target)
            // The new profile's source, before any recreation, which cancels this scope.
            val now = sources.resolve()
            when (val action = switchAction(repo.isStarted, repo.activeSource, now, outcome.metadataChanged)) {
                is SwitchAction.Activate -> repo.activate(action.source)
                SwitchAction.Rematch -> repo.rematch(cancelRunning = true)
                SwitchAction.None -> Unit
            }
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
        // A failed save says so only in the explorer where it happened.
        if (removed is Screen.LocalLibrary || removed is Screen.NetworkExplorer) saveFailed = false
        if (removed is Screen.SourceDetail) {
            removeFailedId = null
            useFailedId = null
        }
        if (removed is Screen.PlexSignIn) plexSaveFailed = false
        if (removed is Screen.PlexLibraries || removed is Screen.JellyfinLibraries) librariesSaveFailed = false
        if (removed is Screen.JellyfinSignIn) jellyfinSaveFailed = false
        if (removed is Screen.NetworkLogin) {
            closeBrowser()
            loginFields = null
            signedIn = null
            loginSaved = null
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

    /** The sign-in for [host], starting from the login [loginStart] allows. */
    fun startLogin(host: String, sourceId: String? = null) {
        if (openingLogin) return
        openingLogin = true
        val from = stack.lastOrNull()
        val start = loginStart(active == Active.Guest, host, sourceId, currentId, server?.host, savedSources)
        val current = server
        scope.launch {
            try {
                val known = when (start) {
                    LoginStart.Empty -> null
                    LoginStart.Current -> current
                    is LoginStart.Saved -> (sources.source(start.sourceId) as? SmbSource)?.server
                }
                // The user may have gone elsewhere while the password was being read.
                if (stack.lastOrNull() != from) return@launch
                loginSaved = known
                loginFields = LoginFields.forHost(host, known)
                signedIn = null
                open(Screen.NetworkLogin(host))
            } finally {
                openingLogin = false
            }
        }
    }

    /**
     * The folder picked in the explorer becomes the library folder: saved, the shared session reset so the player and
     * the scan use the new credentials, its library chosen, and back to the overview.
     */
    fun useFolder(chosen: SmbServer) {
        // A double OK must not pop more than the explorer and the sign-in.
        if (saving || stack.lastOrNull() !is Screen.NetworkExplorer) return
        saving = true
        saveFailed = false
        val previous = source
        scope.launch {
            try {
                sources.choose(chosen)
            } catch (e: CancellationException) {
                saving = false
                throw e
            } catch (e: Exception) {
                // Nothing was changed: stay in the explorer and say so.
                saving = false
                saveFailed = true
                return@launch
            }
            // Read before the reset below, which makes a running scan fail.
            val busyOrOffline = repo.status.value.let {
                it is ScanStatus.Scanning || it is ScanStatus.Matching || it is ScanStatus.Offline
            }
            closeBrowser()
            // Off the main thread: reset() may wait for a connection in progress.
            withContext(Dispatchers.IO) { SmbManager.reset() }
            saving = false
            // The reset may have taken long: the profile may have changed, or the folder been removed.
            val chosenSource = SmbSource(chosen)
            if (sources.stillInUse(chosenSource)) repo.choose(chosenSource, previous, busyOrOffline)
            // Explorer and sign-in off the stack (if the user has not already left), and the page of the source whose
            // folder was changed, which is not the one in use any more: the overview or the source list shows it.
            if (stack.lastOrNull() is Screen.NetworkExplorer) {
                pop()
                pop()
                if (stack.lastOrNull() is Screen.SourceDetail) pop()
            }
        }
    }

    /** As [useFolder], for a folder of local storage picked in its explorer. */
    fun useLocalFolder(chosen: LocalSource) {
        if (saving || stack.lastOrNull() !is Screen.LocalLibrary) return
        saving = true
        saveFailed = false
        val previous = source
        scope.launch {
            try {
                sources.chooseLocal(chosen)
            } catch (e: CancellationException) {
                saving = false
                throw e
            } catch (e: Exception) {
                saving = false
                saveFailed = true
                return@launch
            }
            saving = false
            // No shared connection to reset: a running scan of this same folder keeps going.
            val offline = repo.status.value is ScanStatus.Offline
            if (sources.stillInUse(chosen)) repo.choose(chosen, previous, offline)
            if (stack.lastOrNull() is Screen.LocalLibrary) {
                pop()
                if (stack.lastOrNull() is Screen.SourceDetail) pop()
            }
        }
    }

    /**
     * A finished Plex sign-in is saved. A new source is chosen for this profile, which tells the server what it
     * watches, and its library read; signing in again reads the library of the source in use again.
     */
    fun finishPlex(signed: PlexSignedIn, again: Boolean) {
        val profileId = (active as? Active.User)?.profile?.id ?: return
        val screen = stack.lastOrNull() as? Screen.PlexSignIn ?: return
        if (saving) return
        saving = true
        plexSaveFailed = false
        val previous = source
        scope.launch {
            try {
                val saver = PlexSignInSaver(
                    SourceGraph.plexAccounts(context), SourceGraph.plexSession(context), sources,
                )
                if (again) saver.renew(signed) else saver.add(signed)
            } catch (e: CancellationException) {
                saving = false
                throw e
            } catch (_: Exception) {
                saving = false
                if (stack.lastOrNull() === screen) plexSaveFailed = true
                return@launch
            }
            // An "off" already chosen by this profile stays.
            if (!again && PlexReportPrefs.get(context, signed.source.id, profileId) == null) {
                PlexReportPrefs.set(context, signed.source.id, profileId, true)
            }
            val offline = repo.status.value.let { it is ScanStatus.Offline || it is ScanStatus.Scanning }
            if (sources.stillInUse(signed.source)) {
                // A renewed token does not change the access: only a restart reads with it.
                if (again) repo.refresh(signed.source, restart = true) else repo.choose(signed.source, previous, offline)
            }
            if (stack.lastOrNull() === screen) {
                pop()
                // A new source: back to the library page, which shows it being read.
                if (!again && stack.lastOrNull() == Screen.Sources) pop()
            }
            // Last: until the screen is gone it cannot be left.
            saving = false
        }
    }

    /** As [finishPlex]. [saver] holds the account signed in, and gives it up if the source cannot be saved. */
    fun finishJellyfin(saver: JellyfinSignInSaver, signed: JellyfinSource, again: Boolean) {
        val profileId = (active as? Active.User)?.profile?.id ?: return
        val screen = stack.lastOrNull() as? Screen.JellyfinSignIn ?: return
        if (saving) return
        saving = true
        jellyfinSaveFailed = false
        val previous = source
        scope.launch {
            try {
                // Signing in again has saved the account already, and the source is as it was.
                if (!again) saver.choose(signed)
            } catch (e: CancellationException) {
                saving = false
                throw e
            } catch (_: Exception) {
                saving = false
                if (stack.lastOrNull() === screen) jellyfinSaveFailed = true
                return@launch
            }
            // An "off" already chosen by this profile stays.
            if (!again && PlexReportPrefs.get(context, signed.id, profileId) == null) {
                PlexReportPrefs.set(context, signed.id, profileId, true)
            }
            val offline = repo.status.value.let { it is ScanStatus.Offline || it is ScanStatus.Scanning }
            if (sources.stillInUse(signed)) {
                // A new token does not change the access: only a restart reads with it.
                if (again) repo.refresh(signed, restart = true) else repo.choose(signed, previous, offline)
            }
            if (stack.lastOrNull() === screen) {
                pop()
                if (!again && stack.lastOrNull() == Screen.Sources) pop()
            }
            saving = false
        }
    }

    /**
     * The libraries chosen for a saved Plex source are saved and, if they changed, read again. The profile keeps
     * the source it was using.
     */
    fun saveLibraries(chosen: PlexSource) {
        val screen = stack.lastOrNull() as? Screen.PlexLibraries ?: return
        if (saving) return
        saving = true
        librariesSaveFailed = false
        scope.launch {
            try {
                // Whole even if the caller is cancelled: a saved choice is never left unread.
                withContext(NonCancellable) {
                    sources.setPlexLibraries(chosen)?.let { repo.contentsChanged(it, inUse = sources.stillInUse(it)) }
                }
            } catch (e: CancellationException) {
                saving = false
                throw e
            } catch (_: Exception) {
                saving = false
                if (stack.lastOrNull() === screen) librariesSaveFailed = true
                return@launch
            }
            if (stack.lastOrNull() === screen) pop()
            saving = false
        }
    }

    /** As [saveLibraries]. */
    fun saveJellyfinLibraries(chosen: JellyfinSource) {
        val screen = stack.lastOrNull() as? Screen.JellyfinLibraries ?: return
        if (saving) return
        saving = true
        librariesSaveFailed = false
        scope.launch {
            try {
                withContext(NonCancellable) {
                    sources.setJellyfinLibraries(chosen)
                        ?.let { repo.contentsChanged(it, inUse = sources.stillInUse(it)) }
                }
            } catch (e: CancellationException) {
                saving = false
                throw e
            } catch (_: Exception) {
                saving = false
                if (stack.lastOrNull() === screen) librariesSaveFailed = true
                return@launch
            }
            if (stack.lastOrNull() === screen) pop()
            saving = false
        }
    }

    /** The saved source becomes the one of who is using the app, and its library is shown. */
    fun useSource(id: String) {
        useFailedId = null
        removeFailedId = null
        scope.launch {
            val source = try {
                sources.use(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                useFailedId = id
                return@launch
            } ?: return@launch
            if (sources.stillInUse(source)) repo.activate(source)
        }
    }

    /** Deletes a saved source with its library; its page closes by itself once it is gone. */
    fun removeSource(id: String) {
        if (removing) return
        removing = true
        removeFailedId = null
        useFailedId = null
        scope.launch {
            var removedServer: SmbServer? = null
            var removedJellyfin: JellyfinSource? = null
            val removed = try {
                // Read while it is still there: it says which session is its own.
                removedServer = (sources.source(id) as? SmbSource)?.server
                removedJellyfin = savedSources.firstOrNull { it.id == id }?.jellyfin
                sources.remove(id) {
                    repo.clearById(id)
                    // The same server and account would get the same id again.
                    PlexReportPrefs.removeSource(context, id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                removeFailedId = id // the source stays on screen
                false
            } finally {
                removing = false
            }
            val jellyfin = removedJellyfin
            if (removed && jellyfin != null) {
                val key = JellyfinAccountKey(jellyfin.serverId, jellyfin.userId)
                val told = SourceGraph.jellyfinCleaner(context).serverTold(key)
                // Never over something else the user went on to do.
                val top = stack.lastOrNull()
                // The removed source's page may not have closed yet: it closes itself once uncovered.
                val own = top is Screen.SourceDetail && top.id == id
                if (told == false && (own || top == Screen.Sources || top == Screen.Network || top == Screen.Settings)) {
                    open(Screen.JellyfinNotTold(jellyfinName(jellyfin.serverName)))
                }
            }
            val gone = removedServer
            if (!removed || gone == null) return@launch
            val now = ((sources.current.value as? CurrentSource.Known)?.source as? SmbSource)?.server
            // Off the main thread: reset() may wait for a connection in progress.
            withContext(Dispatchers.IO) { SmbManager.resetIf { dropsSession(it, gone, now) } }
        }
    }

    // When progress or a watched mark was last changed by hand on a detail page, by mediaKey: what a server saved
    // before that is not shown or resumed again.
    val clearedAt = remember(navKey) { mutableStateMapOf<String, Long>() }
    // How many such changes each has had: a reading of the server started before one of them is not used.
    val handChanges = remember(navKey) { mutableStateMapOf<String, Int>() }
    // What the server of the source in use has to resume, for Home. Held here, not by Home: on return from another
    // screen the tile to focus must be there in the first frame.
    var serverResume by remember(navKey, source?.id) { mutableStateOf<ServerResume?>(null) }
    val libRefs = remember(lib) { libraryRefs(lib) }
    val resumeMatched = remember(libRefs, serverResume?.byId) {
        serverResume?.let { resumeByTitle(libRefs, it.byId, ::serverIdsOf) }.orEmpty()
    }

    fun changedByHand(ref: MediaRef, seen: SeenPosition?) {
        // Home may have read a later position than the page did.
        val held = resumeMatched.entries.firstOrNull { it.key.mediaKey == ref.mediaKey }?.value
        val playedAtMs = listOfNotNull(seen?.position?.playedAtMs, held?.position?.playedAtMs).maxOrNull()
        clearedAt[ref.mediaKey] = clearedAtMs(System.currentTimeMillis(), playedAtMs)
        handChanges[ref.mediaKey] = (handChanges[ref.mediaKey] ?: 0) + 1
    }

    // A file of a drive that is not connected, waiting in the dialog that asks for the drive.
    var needsDrive by remember(navKey) { mutableStateOf<Screen.Playback?>(null) }
    var lookingForDrive by remember(navKey) { mutableStateOf(false) }

    // A file of a server that could not be played: its dialog is over the page it was asked from.
    var playFailed by remember(navKey) { mutableStateOf<Pair<Screen.Playback, PlayFailure>?>(null) }
    val plexMedia = remember { PlexMediaAccess { SourceGraph.plexSession(context) } }
    val jellyfinMedia = remember { JellyfinMediaAccess { SourceGraph.jellyfinSession(context) } }
    val serverPositions = remember { ServerPositionAccess(plexMedia, jellyfinMedia) }

    /** Leaves the player of [screen], if still on top, and says why its server's file could not be played. */
    fun failPlayback(screen: Screen.Playback, failure: PlayFailure) {
        if (stack.lastOrNull() != screen) return
        pop()
        playFailed = screen to failure
        // The list is behind the server: read it again.
        if (failure == PlayFailure.GONE) repo.refresh(screen.source, force = true)
    }

    /** Opens the player, or first asks for the drive the file is on. [retry]: asked again from that dialog. */
    fun openPlayback(screen: Screen.Playback, retry: Boolean = false) {
        val from = screen.source as? LocalSource ?: return open(screen)
        // A double OK must not open two players.
        if (lookingForDrive) return
        // Without the permission nothing can be read: the local library asks for it.
        if (!currentStorageAccess(context).canRead) {
            needsDrive = null
            return open(Screen.LocalLibrary())
        }
        lookingForDrive = true
        val top = stack.lastOrNull()
        scope.launch {
            val mounted = readableVolumeKeys(context)
            lookingForDrive = false
            // The user may have gone elsewhere, or closed the dialog, in the meantime.
            if (stack.lastOrNull() !== top || (retry && needsDrive !== screen)) return@launch
            if (driveMissing(from, mounted)) {
                needsDrive = screen
            } else {
                needsDrive = null
                open(screen)
            }
        }
    }

    /** Titles marked by hand in the library of a server are marked there too, if [who] reports to it. */
    fun markOnServer(who: Active, refs: List<MediaRef>, watched: Boolean) {
        val from = source as? ServerSource ?: return
        val profileId = (who as? Active.User)?.profile?.id ?: return
        val library = lib?.takeIf { it.sourceId == from.id } ?: return
        val keys = when (from) {
            is PlexSource -> plexRatingKeys(library, refs)
            is JellyfinSource -> jellyfinItemIds(library, refs)
        }
        SourceGraph.reporter(context).setWatched(from, profileId, keys, watched)
    }

    /** "Remove progress" is told to a server whose position is read back, or the next play would bring it back. */
    fun clearOnServer(who: Active, refs: List<MediaRef>) {
        val from = source as? ServerSource ?: return
        val profileId = (who as? Active.User)?.profile?.id ?: return
        val library = lib?.takeIf { it.sourceId == from.id } ?: return
        SourceGraph.reporter(context).clearPositions(from, profileId, positionIds(from, library, refs))
    }

    /** As [clearOnServer] for titles marked unwatched. Plex's mark, sent by [markOnServer], forgets the position too. */
    fun clearUnwatchedOnServer(who: Active, refs: List<MediaRef>) {
        if (source is JellyfinSource) clearOnServer(who, refs)
    }

    fun play(file: FileRef, ref: MediaRef?, startMs: Long, info: PlaybackInfo?, fromStart: Boolean = false) {
        val from = source ?: return
        // The file belongs to the library it was listed in: never opened through another source.
        if (repo.library.value?.sourceId != from.id) return
        openPlayback(
            Screen.Playback(from, entryOf(file), ref = ref, startMs = startMs, info = info, fromStart = fromStart),
        )
    }

    /** The title of the active library that the local file [path] of the volume [volumeKey] is; null if none. */
    fun localRef(volumeKey: String, path: String): MediaRef? {
        val from = (source as? LocalSource)?.takeIf { it.volumeId == volumeKey } ?: return null
        return if (lib?.sourceId == from.id) libRefs[path] else null
    }

    /** Null for a volume that cannot be recognised again: nothing is remembered about its files. */
    fun localFileKey(volume: LocalVolume, path: String): String? = volume.id?.let { MediaKeys.file(it, path) }

    /**
     * A local video, from the explorer or as the next episode. One of the active library plays as from its detail
     * page; any other one has its own history.
     */
    fun localPlayback(volume: LocalVolume, entry: RemoteEntry, user: UserState, startOver: Boolean): Screen.Playback {
        val video = SmbEntry(entry.name, entry.path, false, entry.size, entry.modifiedMs)
        val active = (source as? LocalSource)?.takeIf { it.volumeId == volume.key }
        val library = repo.library.value
        val screen = active?.let { from ->
            when (val hit = libraryHit(library, from.id, entry.path)) {
                null -> null
                is LibraryHit.Movie -> CatalogMapper.movieDetail(library, hit.key, user)?.let {
                    val start = if (startOver) 0L else DetailLogic.resumeMs(it.progress)
                    Screen.Playback(from, video, it.ref, start, PlaybackInfo.movie(it, fmt))
                }
                is LibraryHit.Episode -> CatalogMapper.showDetail(library, hit.showKey, user, fmt)?.let { show ->
                    show.seasons.flatMap { it.episodes }.firstOrNull { it.ref.mediaKey == hit.mediaKey }?.let { ep ->
                        val start = if (startOver) 0L else DetailLogic.episodeStartMs(ep)
                        Screen.Playback(from, video, ep.ref, start, PlaybackInfo.episode(show.item, ep, fmt))
                    }
                }
            }
        }
        if (screen != null) return screen
        val fileKey = localFileKey(volume, entry.path)
        val start = if (startOver) 0L else fileKey?.let { user.files[it]?.positionMs } ?: 0L
        return Screen.Playback(
            LocalSource(volume.key, volume.label, ""), video, startMs = start, fileKey = fileKey,
        )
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
            // What is browsed: without the profile's hidden titles. Not recomputed at a progress save.
            val visible = remember(lib, user.hidden) { lib?.visibleTo(user.hidden) }
            val movies = remember(visible) { CatalogMapper.movies(visible) }
            holder.SaveableStateProvider(screenKeyOf(screen)) {
                when (screen) {
                    Screen.Home -> {
                        // As on the detail pages, for what the server has to resume.
                        val from = source as? ServerSource
                        val profileId = (who as? Active.User)?.profile?.id
                        val reading = from != null && profileId != null && lib?.sourceId == from.id &&
                            SourceGraph.reporter(context).reports(from.id, profileId)
                        LaunchedEffect(reading, source) {
                            if (!reading || from == null) return@LaunchedEffect
                            var first = true
                            suspend fun read(): ServerResume? {
                                val before = handChanges.toMap()
                                return serverPositions.resumePositions(from)?.let { ServerResume(it, before) }
                            }
                            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                                delay(RESUME_READ_DELAY_MS)
                                val got = if (first) withOneRetry(::read) else read()
                                first = false
                                if (got != null) serverResume = got
                            }
                        }
                        val cleared = clearedAt.toMap()
                        val changes = handChanges.toMap()
                        // The history with the server's positions, for the "Continue watching" row only.
                        val homeUser = remember(user, lib, serverResume, cleared, changes, reading) {
                            val held = serverResume
                            if (!reading || held == null || resumeMatched.isEmpty()) {
                                user
                            } else {
                                val history = UserStateIndex(user)
                                user.withServer(held.stillValid(resumeMatched, changes)) {
                                    kinoraAtMs(history, it, cleared[it.mediaKey])
                                }
                            }
                        }
                        val hiddenKeys = remember(lib, visible) {
                            visible?.let { lib?.keysLeftOutOf(it) }.orEmpty()
                        }
                        val model = remember(visible, hiddenKeys, homeUser, fmt) {
                            CatalogMapper.home(visible, homeUser, System.currentTimeMillis(), fmt, hiddenKeys)
                        }
                        val shows = remember(visible) { CatalogMapper.shows(visible) }
                        val favShows = remember(shows, user, hiddenKeys) {
                            CatalogMapper.favoriteShowKeys(shows, user, hiddenKeys)
                        }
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
                            // Empty only because of what is hidden.
                            moviesAllHidden = movies.isEmpty() && !lib?.movies.isNullOrEmpty(),
                            showsAllHidden = shows.isEmpty() && !lib?.shows.isNullOrEmpty(),
                            status = scanStatus,
                            tmdb = tmdb,
                            noSource = (currentSource as? CurrentSource.Known)?.let { it.source == null } == true,
                            onOpenLibrary = { open(Screen.LibrarySettings) },
                            onOpen = { item ->
                                open(
                                    if (item.type == MediaType.MOVIE) Screen.MovieDetail(item.key) else Screen.ShowDetail(item.key),
                                )
                            },
                            onOpenCollection = { open(Screen.CollectionGrid(it)) },
                            onResume = { c -> resume(c, lib, homeUser, fmt, ::open, ::play) },
                            updateAvailable = availableVersion != null,
                            serverContinue = reading,
                            onMenuAction = { action ->
                                when (action) {
                                    MenuAction.REFRESH -> source?.let { repo.refresh(it, force = true) }
                                    MenuAction.NETWORK -> open(Screen.Network)
                                    MenuAction.SETTINGS -> open(Screen.Settings)
                                    // The profile entry opens the switcher inside Home.
                                    MenuAction.ABOUT -> open(Screen.About)
                                    MenuAction.PROFILE -> Unit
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
                        val base = remember(lib, user, screen.key) { CatalogMapper.movieDetail(lib, screen.key, user) }
                        // The server's position, for a movie of a server whose position this profile reads back on Play.
                        val from = source as? ServerSource
                        val profileId = (who as? Active.User)?.profile?.id
                        val reading = from != null && profileId != null && lib?.sourceId == from.id &&
                            SourceGraph.reporter(context).reports(from.id, profileId)
                        val path = base?.let { DetailLogic.mainFile(it.files)?.path }
                        val titleIds by produceState<List<String>?>(null, reading, lib, base?.ref) {
                            val library = lib
                            val ref = base?.ref
                            value = if (!reading || from == null || library == null || ref == null) {
                                null
                            } else {
                                withContext(Dispatchers.Default) { positionIds(from, library, listOf(ref)) }
                            }
                        }
                        var seen by remember(reading, from?.id, profileId, path) { mutableStateOf<SeenPosition?>(null) }
                        LaunchedEffect(reading, from?.id, profileId, path, titleIds) {
                            val ids = titleIds
                            if (!reading || from == null || path == null || ids == null) return@LaunchedEffect
                            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                                val key = base?.ref?.mediaKey ?: return@repeatOnLifecycle
                                val before = handChanges.toMap()
                                val got = serverPositions.moviePosition(from, path, key, ids) ?: return@repeatOnLifecycle
                                unchangedSince(mapOf(key to got), before, handChanges)[key]?.let { seen = it }
                            }
                        }
                        val cleared = base?.let { clearedAt[it.ref.mediaKey] }
                        val model = remember(base, seen, cleared) {
                            val found = seen
                            if (base == null || found == null) {
                                base
                            } else {
                                base.withServer(found, kinoraAtMs(UserStateIndex(user), base.ref, cleared))
                            }
                        }
                        val state = titleRefresh[TitleId(TitleType.MOVIE, screen.key)]
                        // Merged into another title (a fix, a refresh, a scan): its page takes the place of this one.
                        val merged = if (base != null) {
                            null
                        } else {
                            mergedKey(state, screen.key) ?: lib?.survivingKey(TitleType.MOVIE, screen.key)
                        }
                        LaunchedEffect(merged) {
                            if (merged != null && stack.lastOrNull() == screen) {
                                if (changedOn == screen.key) startOnOptions = merged
                                replaceTop(Screen.MovieDetail(merged))
                            }
                        }
                        val item = remember(lib, screen.key) { lib?.movies?.firstOrNull { it.key == screen.key } }
                        val fixUi = remember(item, screen, who, navKey) {
                            FixMetadataUi(
                                locked = who == Active.Guest,
                                fileTitle = item?.localTitle.orEmpty(),
                                fileYear = item?.ownYear,
                                currentId = item?.meta?.tmdbId,
                                search = { query, automatic ->
                                    titleSearch.search(TitleType.MOVIE, query, item?.localTitle.orEmpty(), automatic)
                                },
                                apply = { id ->
                                    changedOn = screen.key
                                    repo.fixTitle(TitleType.MOVIE, screen.key, id).also { pending ->
                                        // A fix of one of two merged titles leaves this page in place: go to the one fixed.
                                        scope.launch {
                                            val done = pending.await() as? TitleResult.Done ?: return@launch
                                            if (done.key == screen.key || stack.lastOrNull() != screen) return@launch
                                            startOnOptions = done.key
                                            replaceTop(Screen.MovieDetail(done.key))
                                        }
                                    }
                                },
                                reset = {
                                    changedOn = screen.key
                                    repo.resetTitle(TitleType.MOVIE, screen.key)
                                },
                                hasFix = { repo.hasFix(TitleType.MOVIE, screen.key) },
                                openTmdbSettings = { open(Screen.Tmdb) },
                            )
                        }
                        // Nothing for the frame before the replacement: the page is not gone.
                        if (merged == null) MovieDetailScreen(
                            model = model,
                            refresh = MetadataRefreshUi(state, tmdb != TmdbAvailability.NO_KEY),
                            onRefreshMetadata = {
                                changedOn = screen.key
                                repo.refreshTitle(TitleType.MOVIE, screen.key)
                            },
                            onOptionsClosed = { repo.dismissRefresh(TitleType.MOVIE, screen.key) },
                            fix = fixUi,
                            onHide = {
                                val movie = lib?.movies?.firstOrNull { it.key == screen.key }
                                // A double OK must not leave two pages.
                                if (model != null && movie != null && stack.lastOrNull() == screen) {
                                    val id = matchedId(movie.match, movie.meta?.tmdbId)
                                    userRepo.hide(screen.key, UserMediaType.MOVIE, id, model.item.title, model.item.year)
                                    pop()
                                }
                            },
                            startOnOptions = startOnOptions == screen.key,
                            onStartedOnOptions = { startOnOptions = null },
                            onPlay = { file, startMs -> play(file, model?.ref, startMs, model?.let { PlaybackInfo.movie(it, fmt) }) },
                            onRestart = { file ->
                                val info = model?.let { PlaybackInfo.movie(it, fmt) }
                                play(file, model?.ref, 0L, info, fromStart = true)
                            },
                            onToggleFavorite = { model?.let { userRepo.toggleFavorite(it.ref) } },
                            onSetWatched = { watched ->
                                model?.let {
                                    // Asked before the history changes: it tells what is new.
                                    markOnServer(who, refsToMark(userRepo.state.value, listOf(it.ref), watched), watched)
                                    changedByHand(it.ref, seen)
                                    userRepo.setWatched(listOf(it.ref), watched)
                                    if (!watched) clearUnwatchedOnServer(who, listOf(it.ref))
                                }
                            },
                            onClearProgress = {
                                model?.let {
                                    clearOnServer(who, listOf(it.ref))
                                    changedByHand(it.ref, seen)
                                    clearProgress(userRepo, it.ref)
                                }
                            },
                        )
                    }
                    is Screen.ShowDetail -> {
                        val base = remember(lib, user, screen.key, fmt) { CatalogMapper.showDetail(lib, screen.key, user, fmt) }
                        // As on the movie page, for the episodes of the season on screen.
                        val from = source as? ServerSource
                        val profileId = (who as? Active.User)?.profile?.id
                        val reading = from != null && profileId != null && lib?.sourceId == from.id &&
                            SourceGraph.reporter(context).reports(from.id, profileId)
                        var shownSeason by remember(screen.key) { mutableStateOf<Int?>(null) }
                        var seen by remember(reading, from?.id, profileId, screen.key) {
                            mutableStateOf(emptyMap<String, SeenPosition>())
                        }
                        LaunchedEffect(reading, from?.id, profileId, screen.key, shownSeason) {
                            val season = shownSeason
                            if (!reading || from == null || season == null) return@LaunchedEffect
                            // Not one request for every tab passed over.
                            delay(SEASON_READ_DELAY_MS)
                            val library = lib ?: return@LaunchedEffect
                            val titles = withContext(Dispatchers.Default) {
                                serverPositions.seasonTitles(from, library, screen.key, season)
                            }
                            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                                val before = handChanges.toMap()
                                val got = serverPositions.seasonPositions(from, titles)
                                seen = seen + unchangedSince(got, before, handChanges)
                            }
                        }
                        val cleared = clearedAt.toMap()
                        val model = remember(base, seen, cleared) {
                            if (base == null || seen.isEmpty()) {
                                base
                            } else {
                                val history = UserStateIndex(user)
                                base.withServer(seen) { kinoraAtMs(history, it, cleared[it.mediaKey]) }
                            }
                        }
                        val state = titleRefresh[TitleId(TitleType.SHOW, screen.key)]
                        val merged = if (base != null) {
                            null
                        } else {
                            mergedKey(state, screen.key) ?: lib?.survivingKey(TitleType.SHOW, screen.key)
                        }
                        LaunchedEffect(merged) {
                            if (merged != null && stack.lastOrNull() == screen) {
                                if (changedOn == screen.key) startOnOptions = merged
                                replaceTop(Screen.ShowDetail(merged))
                            }
                        }
                        val item = remember(lib, screen.key) { lib?.shows?.firstOrNull { it.key == screen.key } }
                        val fixUi = remember(item, screen, who, navKey) {
                            FixMetadataUi(
                                locked = who == Active.Guest,
                                fileTitle = item?.localTitle.orEmpty(),
                                fileYear = item?.ownYear,
                                currentId = item?.meta?.tmdbId,
                                search = { query, automatic ->
                                    titleSearch.search(TitleType.SHOW, query, item?.localTitle.orEmpty(), automatic)
                                },
                                apply = { id ->
                                    changedOn = screen.key
                                    repo.fixTitle(TitleType.SHOW, screen.key, id).also { pending ->
                                        // A fix of one of two merged titles leaves this page in place: go to the one fixed.
                                        scope.launch {
                                            val done = pending.await() as? TitleResult.Done ?: return@launch
                                            if (done.key == screen.key || stack.lastOrNull() != screen) return@launch
                                            startOnOptions = done.key
                                            replaceTop(Screen.ShowDetail(done.key))
                                        }
                                    }
                                },
                                reset = {
                                    changedOn = screen.key
                                    repo.resetTitle(TitleType.SHOW, screen.key)
                                },
                                hasFix = { repo.hasFix(TitleType.SHOW, screen.key) },
                                openTmdbSettings = { open(Screen.Tmdb) },
                            )
                        }
                        if (merged == null) ShowDetailScreen(
                            model = model,
                            refresh = MetadataRefreshUi(state, tmdb != TmdbAvailability.NO_KEY),
                            onRefreshMetadata = {
                                changedOn = screen.key
                                repo.refreshTitle(TitleType.SHOW, screen.key)
                            },
                            onOptionsClosed = { repo.dismissRefresh(TitleType.SHOW, screen.key) },
                            fix = fixUi,
                            onHide = {
                                val show = lib?.shows?.firstOrNull { it.key == screen.key }
                                if (model != null && show != null && stack.lastOrNull() == screen) {
                                    val id = matchedId(show.match, show.meta?.tmdbId)
                                    userRepo.hide(screen.key, UserMediaType.SHOW, id, model.item.title, model.item.year)
                                    pop()
                                }
                            },
                            startOnOptions = startOnOptions == screen.key,
                            onStartedOnOptions = { startOnOptions = null },
                            onPlayEpisode = { ep, startMs ->
                                play(ep.file, ep.ref, startMs, model?.let { PlaybackInfo.episode(it.item, ep, fmt) })
                            },
                            onPlayFromStart = { ep ->
                                val info = model?.let { PlaybackInfo.episode(it.item, ep, fmt) }
                                play(ep.file, ep.ref, 0L, info, fromStart = true)
                            },
                            onToggleFavorite = { model?.let { userRepo.toggleFavorite(it.ref) } },
                            onSetWatched = { refs, watched ->
                                markOnServer(who, refsToMark(userRepo.state.value, refs, watched), watched)
                                refs.forEach { changedByHand(it, seen[it.mediaKey]) }
                                userRepo.setWatched(refs, watched)
                                if (!watched) clearUnwatchedOnServer(who, refs)
                            },
                            onSeasonShown = { shownSeason = it },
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
                        sourceName = sourceName(source),
                        onProfiles = { open(Screen.Profiles) },
                        onAudioSubtitles = { open(Screen.AudioSubtitles) },
                        onPlayback = { open(Screen.PlaybackSettings) },
                        onLanguage = { open(Screen.Language) },
                        onLibrary = { open(Screen.LibrarySettings) },
                        availableVersion = availableVersion,
                        onAbout = { open(Screen.About) },
                    )
                    Screen.About -> AboutScreen(
                        onOpen = updates::forgetFailure,
                        update = update,
                        onCheck = updates::checkNow,
                        onUpdateAvailable = { open(Screen.UpdateInfo) },
                        onAutomatic = updates::setAutomatic,
                        onCredits = { open(Screen.Credits) },
                        onPrivacy = { open(Screen.Privacy) },
                    )
                    Screen.UpdateInfo -> if (availableVersion != null) {
                        UpdateInfoScreen(availableVersion)
                    } else {
                        // Nothing to offer any more: go back, outside the composition.
                        LaunchedEffect(screen) { if (stack.lastOrNull() == screen) pop() }
                    }
                    Screen.Credits -> CreditsScreen(onOpen = { open(Screen.LicenseText(it)) })
                    is Screen.LicenseText -> LicenseTextScreen(screen.id)
                    Screen.Privacy -> PrivacyScreen()
                    Screen.LibrarySettings -> {
                        // The counts are of the whole library, hidden titles included.
                        val allMovies = remember(lib) { lib?.movies.orEmpty().distinctBy { it.key }.size }
                        val allShows = remember(lib) { lib?.shows.orEmpty().distinctBy { it.key }.size }
                        val hiddenCount = remember(lib, user.hidden) { hiddenRows(user.hidden, lib).size }
                        LibraryScreen(
                            sourceName = sourceName(source),
                            // With a local folder or a server in use, the network still has its saved PCs.
                            serverName = server?.host
                                ?: savedSources.firstNotNullOfOrNull { it.server?.host }.takeIf { source is LocalSource || source is ServerSource },
                            status = scanStatus,
                            lastScanMs = lib?.lastScanMs,
                            movies = allMovies,
                            shows = allShows,
                            hiddenCount = hiddenCount,
                            onHidden = { open(Screen.HiddenTitles) },
                            onUpdate = {
                                source?.let {
                                    val expired = (scanStatus as? ScanStatus.Offline)?.kind == SourceProblem.Kind.SIGN_IN
                                    if (it is ServerSource && expired && who != Active.Guest) {
                                        signInScreen(it.type, it.id)?.let { screen -> open(screen) }
                                    } else {
                                        repo.refresh(it, force = true)
                                    }
                                }
                            },
                            onSource = { open(Screen.Sources) },
                            onLocal = { open(Screen.LocalLibrary()) },
                            onNetwork = { open(Screen.Network) },
                            onExternal = { open(Screen.ExternalDatabases) },
                            serverType = (source as? ServerSource)?.type,
                        )
                    }
                    Screen.HiddenTitles -> {
                        val rows = remember(lib, user.hidden) { hiddenRows(user.hidden, lib) }
                        HiddenTitlesScreen(rows = rows, onShow = { userRepo.unhide(it.keys) })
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
                            saved = savedSources,
                            currentId = currentId,
                            scanStatus = scanStatus,
                            prefillHost = prefill.host,
                            onSource = { open(Screen.SourceDetail(it, fromNetwork = true)) },
                            onAdd = { startLogin(it) },
                        )
                    }
                    Screen.Sources -> if (loaded) {
                        SourcesScreen(
                            sources = savedSources,
                            currentId = currentId,
                            profileName = profileName(who, registry.profiles),
                            onSource = { open(Screen.SourceDetail(it, fromNetwork = false)) },
                            onAddLocal = { open(Screen.LocalLibrary()) },
                            onAddNetwork = { open(Screen.Network) },
                            onAddPlex = { open(Screen.PlexSignIn()) },
                            onAddJellyfin = { open(Screen.JellyfinSignIn()) },
                        )
                    }
                    is Screen.SourceDetail -> {
                        val saved = savedSources.firstOrNull { it.id == screen.id }
                        if (saved == null) {
                            // Removed: back to where it was listed, outside the composition.
                            LaunchedEffect(screen) { if (stack.lastOrNull() == screen) pop() }
                        } else {
                            val inUse = saved.id == currentId
                            // Read again when the library in memory changes, if it is this source's.
                            val counts by produceState(Triple(0, 0, 0), saved.id, lib.takeIf { inUse }) {
                                value = withContext(Dispatchers.Default) {
                                    val library = repo.savedLibrary(saved.id)
                                    Triple(
                                        CatalogMapper.movies(library).size,
                                        CatalogMapper.shows(library).size,
                                        library?.leftOut ?: 0,
                                    )
                                }
                            }
                            // The guest reports nothing and has nothing stored.
                            val reporter = (who as? Active.User)?.profile?.id
                            var reportStored by remember(saved.id, reporter) {
                                mutableStateOf(reporter?.let { PlexReportPrefs.get(context, saved.id, it) })
                            }
                            SourceDetailScreen(
                                source = saved,
                                inUse = inUse,
                                profileName = profileName(who, registry.profiles),
                                movies = counts.first,
                                shows = counts.second,
                                leftOut = counts.third,
                                reporting = plexReporting(guest = reporter == null, stored = reportStored),
                                onReporting = { on ->
                                    reporter?.let {
                                        PlexReportPrefs.set(context, saved.id, it, on)
                                        reportStored = on
                                    }
                                },
                                sharedAccount = sharesAccount(saved, savedSources),
                                onSignInAgain = { saved.remote?.let { signInScreen(it.type, saved.id) }?.let { open(it) } },
                                onLibraries = { saved.remote?.let { librariesScreen(it.type, saved.id) }?.let { open(it) } },
                                onAddress = { open(Screen.JellyfinAddress(saved.id)) },
                                scanStatus = scanStatus,
                                useFailed = useFailedId == saved.id,
                                removeFailed = removeFailedId == saved.id,
                                // The source in use is checked with the login it is being read with.
                                withPassword = { server.takeIf { inUse } ?: (sources.source(saved.id) as? SmbSource)?.server },
                                otherUsers = {
                                    val others = registry.profiles.filter { it.id != who.key }
                                    val ids = sources.usersOf(saved.id, others.map { it.id })
                                    others.filter { it.id in ids }.map { it.name }
                                },
                                onUse = { useSource(saved.id) },
                                onChangeFolder = {
                                    val local = saved.local
                                    if (local != null) {
                                        open(Screen.LocalLibrary(local.volumeId, local.folder))
                                    } else {
                                        saved.server?.let { startLogin(it.host, saved.id) }
                                    }
                                },
                                onRemove = { removeSource(saved.id) },
                                // Only the source in use: the browser shares the player's connection.
                                onOpen = if (screen.fromNetwork && inUse) {
                                    { open(Screen.Browser(it.folder)) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                    is Screen.NetworkLogin -> loginFields?.let { fields ->
                        NetworkLoginScreen(
                            fields = fields,
                            saved = loginSaved,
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
                                otherCurrent = folderPlace(source).takeIf { server == null },
                                profileName = profileName(who, registry.profiles),
                                saveFailed = saveFailed,
                                onUseFolder = ::useFolder,
                            )
                        }
                    }
                    is Screen.LocalLibrary -> if (loaded) {
                        // Built once: every row of the explorer looks its history up.
                        val index = remember(user) { UserStateIndex(user) }
                        LocalLibraryScreen(
                            start = LocalNav(screen.volume, screen.folder),
                            current = source,
                            profileName = profileName(who, registry.profiles),
                            saveFailed = saveFailed,
                            onUseFolder = ::useLocalFolder,
                            statusOf = { volume, entry ->
                                fileStatus(user, index, localRef(volume.key, entry.path), localFileKey(volume, entry.path))
                            },
                            onPlay = { volume, entry, startOver ->
                                openPlayback(localPlayback(volume, entry, user, startOver))
                            },
                            onReadable = {
                                if (source is LocalSource) repo.refreshIfStale()
                            },
                            onLeave = ::pop,
                        )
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
                        onPlay = { server?.let { open(Screen.Playback(SmbSource(it), screen.entry)) } },
                        onSpeedTest = { open(Screen.SpeedTest(screen.entry)) },
                    )
                    is Screen.Playback -> {
                        val ref = screen.ref
                        // Show: episodes for the "Episodes" tab and for "Next episode". Recomputed on every
                        // progress save (watched, percentages): it is only a data transformation.
                        val show = remember(lib, user, ref?.itemKey, fmt) {
                            ref?.takeIf { it.type == UserMediaType.EPISODE && lib?.sourceId == screen.source.id }
                                ?.let { CatalogMapper.showDetail(lib, it.itemKey, user, fmt) }
                        }
                        // A local file outside the library: the next episode is looked for in its folder.
                        val outside = (screen.source as? LocalSource)?.takeIf { ref == null }
                        // Kept with the path it was found for: never offered on another file.
                        val lookedUp by produceState<Pair<String, Pair<LocalVolume, NextFile>?>?>(null, outside, screen.entry.path) {
                            val path = screen.entry.path
                            value = outside?.let { from ->
                                path to timedRead { nextLocalEpisode(context, from.volumeId, path) }?.getOrNull()
                            }
                        }
                        val nextFile = lookedUp?.takeIf { outside != null && it.first == screen.entry.path }?.second
                        val episodes = remember(show, ref, nextFile) {
                            val found = nextFile
                            if (found != null) {
                                fileEpisodes(screen.entry, found.second, fmt)
                            } else if (show != null && ref != null) {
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
                        // A local file is looked up on the drive, off the main thread; a server is asked for its file; a
                        // network one opens nothing.
                        val media = if (screen.source is ServerSource) {
                            val found by produceState<PlayableMedia?>(null, screen.source, screen.entry.path) {
                                val from = screen.source as ServerSource
                                // What Kinora holds now: the server is asked after it.
                                val history = UserStateIndex(userRepo.state.value)
                                val profileId = (who as? Active.User)?.profile?.id
                                val titleIds = lib?.takeIf { it.sourceId == from.id }?.let { library ->
                                    ref?.let { positionIds(from, library, listOf(it)) }
                                }
                                val resume = ResumeRequest(
                                    fromStart = screen.fromStart,
                                    reports = profileId != null &&
                                        SourceGraph.reporter(context).reports(from.id, profileId),
                                    positionMs = ref?.let { history.progress(it)?.positionMs } ?: 0L,
                                    atMs = ref?.let { kinoraAtMs(history, it, clearedAt[it.mediaKey]) },
                                    titleIds = titleIds.orEmpty(),
                                    shownMs = screen.startMs,
                                )
                                val asked = when (from) {
                                    is PlexSource -> plexMedia.prepare(from, screen.entry.path, screen.entry.size, resume)
                                    is JellyfinSource ->
                                        jellyfinMedia.prepare(from, screen.entry.path, screen.entry.size, resume)
                                }
                                when (asked) {
                                    is ServerPrepared.Ready -> value = asked.media
                                    is ServerPrepared.Failed -> failPlayback(screen, asked.failure)
                                }
                            }
                            found?.takeIf { it.key == mediaKeyOf(screen.source, screen.entry.path) }
                        } else if (screen.source is LocalSource) {
                            val found by produceState<PlayableMedia?>(null, screen.source, screen.entry.path) {
                                value = withContext(Dispatchers.IO) {
                                    backends.mediaAccess(screen.source).media(screen.source, screen.entry.path)
                                }
                            }
                            found?.takeIf { it.key == mediaKeyOf(screen.source, screen.entry.path) }
                        } else {
                            remember(screen.source, screen.entry.path) {
                                backends.mediaAccess(screen.source).media(screen.source, screen.entry.path)
                            }
                        }
                        // Who is watching is fixed here, with the file: the guest and other sources report nothing.
                        // Made once the server has answered for the file: the player reads it when first shown.
                        val report = remember(screen.source, screen.entry.path, media) {
                            val from = screen.source as? ServerSource
                            val profileId = (who as? Active.User)?.profile?.id
                            if (media == null || from == null || profileId == null) {
                                null
                            } else {
                                SourceGraph.reporter(context)
                                    .playback(from, screen.entry.path, profileId, media.reportDetails)
                            }
                        }
                        val onDrive = screen.source as? LocalSource
                        val removed = remember(onDrive?.volumeId) {
                            onDrive?.let { from ->
                                VolumeEvents.changes(context).filter { removes(it, from.volumeId) }.map { }
                            }
                        }
                        if (media == null) Box(Modifier.fillMaxSize().background(Color.Black)) else PlayerScreen(
                            media = media,
                            report = report,
                            // A server's file deleted meanwhile: the same dialog as when it was already gone.
                            onFileGone = (screen.source as? ServerSource)?.let {
                                { failPlayback(screen, PlayFailure.GONE) }
                            },
                            originalLanguage = originalLanguage,
                            path = screen.entry.path,
                            fileSize = screen.entry.size,
                            startPositionMs = media.startMs ?: screen.startMs,
                            onProgress = ref?.let { r -> { pos: Long, dur: Long -> userRepo.reportPosition(r, pos, dur) } }
                                ?: screen.fileKey?.let { k -> { pos: Long, dur: Long -> userRepo.reportFilePosition(k, pos, dur) } },
                            savedTracks = (ref?.itemKey ?: screen.fileKey)?.let { user.tracks[it] },
                            onTracksChosen = (ref?.itemKey ?: screen.fileKey)?.let { k ->
                                { choice -> userRepo.setTracks(k, choice) }
                            },
                            info = screen.info,
                            episodes = episodes,
                            segmentQuery = ref?.let { r -> SegmentQuery.of(r) },
                            removed = removed,
                            isRemoved = onDrive?.let { from ->
                                suspend { driveMissing(from, readableVolumeKeys(context)) }
                            } ?: media.serverLost?.let { lost -> suspend { lost() } },
                            // Written at once: the system may kill the app along with the drive.
                            onSaveNow = { scope.launch(Dispatchers.IO) { userRepo.flush() } },
                            onRemoved = { savedMs ->
                                if (stack.lastOrNull() == screen) {
                                    replaceTop(
                                        if (onDrive != null) Screen.DriveRemoved(savedMs) else Screen.ServerLost(savedMs),
                                    )
                                }
                            },
                            onPlayEpisode = nextFile?.let { (volume, next) ->
                                { _: EpisodeUi -> replaceTop(localPlayback(volume, next.entry, user, startOver = false)) }
                            } ?: show?.let { s ->
                                { ep: EpisodeUi ->
                                    replaceTop(
                                        Screen.Playback(screen.source, entryOf(ep.file), ep.ref, DetailLogic.episodeStartMs(ep), PlaybackInfo.episode(s.item, ep, fmt)),
                                    )
                                }
                            },
                        )
                    }
                    is Screen.SpeedTest -> server?.let {
                        SpeedTestScreen(it, screen.entry.path, screen.entry.size)
                    }
                    is Screen.DriveRemoved -> DriveRemovedScreen(screen.savedMs, onClose = ::pop)
                    is Screen.PlexSignIn -> {
                        val again = screen.sourceId?.let { id -> savedSources.firstOrNull { it.id == id }?.plex }
                        val name = profileName(who, registry.profiles)
                        if (name == null || (screen.sourceId != null && again == null)) {
                            // The guest cannot sign in, and a removed source has nothing to sign in to.
                            LaunchedEffect(screen) { if (stack.lastOrNull() == screen) pop() }
                        } else {
                            PlexSignInScreen(
                                again = again,
                                profileName = name,
                                saving = saving,
                                saveFailed = plexSaveFailed,
                                reportingOff = { id ->
                                    (who as? Active.User)?.let { PlexReportPrefs.get(context, id, it.profile.id) } == false
                                },
                                onSignedIn = { finishPlex(it, again = again != null) },
                                onLeave = ::pop,
                            )
                        }
                    }
                    is Screen.PlexLibraries -> {
                        val plex = savedSources.firstOrNull { it.id == screen.sourceId }?.plex
                        if (who == Active.Guest || plex == null) {
                            // The guest cannot change a source, and a removed one has no libraries.
                            LaunchedEffect(screen) { if (stack.lastOrNull() == screen) pop() }
                        } else {
                            PlexLibrariesScreen(
                                source = plex,
                                saving = saving,
                                saveFailed = librariesSaveFailed,
                                onSave = ::saveLibraries,
                                onSignInAgain = { open(Screen.PlexSignIn(plex.id)) },
                                onLeave = ::pop,
                            )
                        }
                    }
                    is Screen.JellyfinSignIn -> {
                        val again = screen.sourceId?.let { id -> savedSources.firstOrNull { it.id == id }?.jellyfin }
                        val name = profileName(who, registry.profiles)
                        if (name == null || (screen.sourceId != null && again == null)) {
                            LaunchedEffect(screen) { if (stack.lastOrNull() == screen) pop() }
                        } else {
                            JellyfinSignInScreen(
                                again = again,
                                profileName = name,
                                saving = saving,
                                saveFailed = jellyfinSaveFailed,
                                onSignedIn = { saver, signed -> finishJellyfin(saver, signed, again = again != null) },
                                onRetrySave = { jellyfinSaveFailed = false },
                                onLeave = ::pop,
                            )
                        }
                    }
                    is Screen.JellyfinLibraries -> {
                        val jellyfin = savedSources.firstOrNull { it.id == screen.sourceId }?.jellyfin
                        if (who == Active.Guest || jellyfin == null) {
                            LaunchedEffect(screen) { if (stack.lastOrNull() == screen) pop() }
                        } else {
                            JellyfinLibrariesScreen(
                                source = jellyfin,
                                saving = saving,
                                saveFailed = librariesSaveFailed,
                                onSave = ::saveJellyfinLibraries,
                                onSignInAgain = { open(Screen.JellyfinSignIn(jellyfin.id)) },
                                onAddress = { open(Screen.JellyfinAddress(jellyfin.id)) },
                                onLeave = ::pop,
                            )
                        }
                    }
                    is Screen.JellyfinAddress -> {
                        val jellyfin = savedSources.firstOrNull { it.id == screen.sourceId }?.jellyfin
                        if (who == Active.Guest || jellyfin == null) {
                            LaunchedEffect(screen) { if (stack.lastOrNull() == screen) pop() }
                        } else {
                            JellyfinAddressScreen(
                                source = jellyfin,
                                onMoved = {
                                    // The library is read again from where the server is now.
                                    scope.launch {
                                        if (sources.stillInUse(jellyfin)) repo.refresh(jellyfin, restart = true)
                                        if (stack.lastOrNull() == screen) pop()
                                    }
                                },
                                onSignInAgain = { open(Screen.JellyfinSignIn(jellyfin.id)) },
                                onLeave = ::pop,
                            )
                        }
                    }
                    is Screen.JellyfinNotTold -> JellyfinNotToldScreen(screen.serverName, onClose = ::pop)
                    is Screen.ServerLost -> ServerLostScreen(screen.savedMs, onClose = ::pop)
                }
            }
            playFailed?.let { (asked, failure) ->
                val from = asked.source as ServerSource
                val signIn = failure == PlayFailure.SIGN_IN && who != Active.Guest
                ServerPlayDialog(
                    failure = failure,
                    source = from,
                    type = asked.ref?.type,
                    confirm = when {
                        failure == PlayFailure.UNREACHABLE -> R.string.retry
                        signIn -> serverTexts(from.type).signInAgain
                        else -> null
                    },
                    onConfirm = {
                        playFailed = null
                        if (signIn) {
                            signInScreen(from.type, from.id)?.let { open(it) }
                        } else {
                            openPlayback(asked)
                        }
                    },
                    onClose = { playFailed = null },
                )
            }
            needsDrive?.let { waiting ->
                DriveNeededDialog(
                    type = waiting.ref?.type,
                    onRetry = { openPlayback(waiting, retry = true) },
                    onClose = { needsDrive = null },
                )
            }
        }
    }
    // Composed only while switching, so it is registered after (and wins over) every handler of the content.
    if (switching) BackHandler {}
}

/**
 * The keys of the mounted volumes; null if they cannot be told. Without access to the storage a drive may not be
 * listed although it is connected (before API 30).
 */
private suspend fun readableVolumeKeys(context: Context): List<String>? {
    if (!currentStorageAccess(context).canRead) return null
    return timedRead { LocalVolumes(context).mounted().map { it.key } }?.getOrNull()
}

/** Name of the profile in use as the registry has it now; null for the guest. */
private fun profileName(who: Active, profiles: List<Profile>): String? =
    (who as? Active.User)?.let { user -> profiles.firstOrNull { it.id == user.profile.id }?.name ?: user.profile.name }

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

/** [kinoraAtMs] of [ref] in [history], with when it was changed by hand on its page. */
private fun kinoraAtMs(history: UserStateIndex, ref: MediaRef, clearedAtMs: Long?): Long? =
    kinoraAtMs(history.progress(ref)?.updatedMs, history.watchedAt(ref), clearedAtMs)

/** Rebuilds the SMB entry of a library file (the Video/Play screen uses SmbEntry). */
private fun entryOf(file: FileRef) = SmbEntry(
    name = file.path.substringAfterLast('\\').substringAfterLast('/'),
    path = file.path,
    isFolder = false,
    size = file.size,
    modifiedMs = file.modifiedMs,
)

/** Blocking: lists the folder of [path] on the volume [volumeKey] and picks the next episode in it. */
private fun nextLocalEpisode(context: Context, volumeKey: String, path: String): Pair<LocalVolume, NextFile>? {
    val volume = LocalVolumes(context).mounted().firstOrNull { it.key == volumeKey } ?: return null
    val folder = LocalLister(volume.root).list(path.substringBeforeLast('/', ""))
    return nextEpisodeFile(path.substringAfterLast('/'), folder)?.let { volume to it }
}

/**
 * What the player needs for "Next episode" outside the library: the file on screen and the next one. Their
 * references are placeholders that never reach the history: the switch goes through the file itself.
 */
private fun fileEpisodes(current: SmbEntry, next: NextFile, fmt: FormatStrings): PlayerEpisodes {
    fun episode(season: Int, number: Int?, file: FileRef) = EpisodeUi(
        ref = MediaRef("", "", UserMediaType.EPISODE),
        season = season, episode = number, code = Formats.code(season, number, fmt),
        title = null, overview = null, stillUrl = null, file = file, fraction = null, watched = false,
    )
    val playing = episode(next.season, null, FileRef(current.path, current.size, current.modifiedMs))
    val following = episode(next.season, next.episode, FileRef(next.entry.path, next.entry.size, next.entry.modifiedMs))
    return PlayerEpisodes(
        seasons = listOf(SeasonUi(next.season, null, listOf(playing, following))),
        seasonIndex = 0,
        episodeIndex = 0,
        next = following,
        fallbackImageUrl = null,
    )
}
