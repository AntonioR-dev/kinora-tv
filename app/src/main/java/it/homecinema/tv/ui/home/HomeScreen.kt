@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.home

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.profile.Active
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.CatalogView
import it.homecinema.tv.ui.catalog.CollectionGrouper
import it.homecinema.tv.ui.catalog.ContinueItem
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.HomeModel
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.components.BackdropLayer
import it.homecinema.tv.ui.components.FocusLabelHost
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.components.ScrimStyle
import it.homecinema.tv.ui.components.Section
import it.homecinema.tv.ui.components.TopBar
import it.homecinema.tv.ui.library.CatalogPane
import it.homecinema.tv.ui.library.catalogCountLabel
import it.homecinema.tv.ui.library.LibraryStatusLine
import it.homecinema.tv.ui.library.ViewPrefs
import it.homecinema.tv.ui.profile.ActiveAvatar
import it.homecinema.tv.ui.profile.FocusableCircle
import it.homecinema.tv.ui.profile.ProfileSwitcher
import it.homecinema.tv.ui.profile.key
import it.homecinema.tv.ui.theme.ChromeHeight
import it.homecinema.tv.ui.theme.TopBandHeight
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The tab changes immediately, the section content after 150 ms (docs/METADATA_PLAN.md §1.1). */
private const val SECTION_DELAY_MS = 150L

/** Like `InitialFocus`: wait after the first frame, then a few attempts (lazy rows may arrive later). */
private const val ENTRY_FOCUS_DELAY_MS = 150L
private const val ENTRY_FOCUS_TRIES = 6
private const val ENTRY_FOCUS_RETRY_MS = 100L

/**
 * Home (docs/METADATA_PLAN.md §1.1): full-screen rotating backdrop ([HeroRotator]), top bar with menu, tabs
 * HOME/MOVIES/TV SHOWS and a compact status line; in HOME, the hero area (logo + data row) and rows
 * (Continue watching, Movies, TV Shows, Favorites); in MOVIES and TV SHOWS the catalog ([CatalogPane]).
 * The side menu ([SideMenu]) opens from the bar's button.
 *
 * [model]: Home rows and backdrop pool; [movies]/[shows]: full catalog (sorted).
 * Saved state (rememberSaveable, to be kept under a `SaveableStateProvider` in the caller):
 * section, last focused card per section, row scroll positions, rotator index.
 */
@Composable
fun HomeScreen(
    model: HomeModel,
    movies: List<CatalogItem>,
    shows: List<CatalogItem>,
    status: ScanStatus,
    tmdb: TmdbAvailability,
    /** Who is using the app has no source: none was chosen, or it has been removed. */
    noSource: Boolean,
    onOpenLibrary: () -> Unit,
    onOpen: (CatalogItem) -> Unit,
    onOpenCollection: (Int) -> Unit,
    onResume: (ContinueItem) -> Unit,
    onMenuAction: (MenuAction) -> Unit,
    active: Active,
    profiles: List<Profile>,
    onSwitchProfile: (Active) -> Unit,
    onAddProfile: () -> Unit,
    onProfileSettings: () -> Unit,
    favoriteShowKeys: Set<String> = emptySet(),
    /** There are movies (shows) but all are hidden. */
    moviesAllHidden: Boolean = false,
    showsAllHidden: Boolean = false,
    updateAvailable: Boolean = false,
    /** A server's titles can arrive in "Continue watching" while Home is on screen. */
    serverContinue: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var section by rememberSaveable { mutableStateOf(Section.HOME) }
    var shownSection by rememberSaveable { mutableStateOf(section) }
    var homeFocusKey by rememberSaveable { mutableStateOf<String?>(null) }
    var movieFocusKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showFocusKey by rememberSaveable { mutableStateOf<String?>(null) }
    // Saved card to restore, fixed on entry.
    val entryKey = remember { homeFocusKey }
    // Whether a key has been pressed since Home was entered; read by effects only.
    val keyPressed = remember { booleanArrayOf(false) }
    // Card that [restoreFocus] goes to, only while [focusCard] is working (never the currently focused
    // card, so the FocusRequester does not jump from card to card).
    var restoreKey by remember { mutableStateOf<String?>(null) }
    val currentModel by rememberUpdatedState(model)

    var menuOpen by remember { mutableStateOf(false) }
    var switcherOpen by remember { mutableStateOf(false) }
    // A side panel covers Home: the menu or the profile switcher.
    val panelOpen = menuOpen || switcherOpen
    // The registry entry of the profile in use; null for the guest.
    val profile = (active as? Active.User)?.let { user -> profiles.firstOrNull { it.id == user.profile.id } ?: user.profile }
    var contentHasFocus by remember { mutableStateOf(false) }
    // Focus was on the rows: this holds even if the focused card disappears (e.g. it changes row during
    // matching); it is reset only when focus really goes to the bar or the menu.
    var wasInRows by remember { mutableStateOf(false) }
    var entryFocusDone by remember { mutableStateOf(false) }

    val selectedTabFocus = remember { FocusRequester() }
    val barFocus = remember { FocusRequester() }
    val entryFocus = remember { FocusRequester() }
    val restoreFocus = remember { FocusRequester() }
    val avatarFocus = remember { FocusRequester() }
    val rowsState = rememberLazyListState()
    val chooseSourceFocus = remember { FocusRequester() }

    LaunchedEffect(section) {
        if (shownSection != section) {
            delay(SECTION_DELAY_MS)
            shownSection = section
        }
    }

    val rows = remember(model) { HomeLogic.layout(model) }
    val byKey = remember(movies, shows) { (movies + shows).associateBy { it.key } }
    val homeVisible = shownSection == Section.HOME

    // --- Backdrop and hero ---------------------------------------------------------------
    val resumed = rememberResumed()
    val rotator = rememberHeroRotator(model.heroPool)
    var focusedItem by remember { mutableStateOf<CatalogItem?>(null) }
    var followed by remember { mutableStateOf<CatalogItem?>(null) }
    // Also during the few frames in which the focused card has disappeared and focus is about to return.
    val focusInRows = homeVisible && (contentHasFocus || wasInRows)

    HeroRotation(
        rotator = rotator,
        active = HeroRotator.shouldRotate(resumed, panelOpen, homeVisible, focusInRows),
        // The followed backdrop stays until the rotation moves on to the next one.
        // Reads the current state, not the value captured at composition: with focus in the rows
        // the followed item (the focused card) must stay.
        onAdvance = {
            if (HeroRotator.clearFollowOnAdvance(contentHasFocus || wasInRows)) followed = null
        },
    )
    LaunchedEffect(focusedItem, focusInRows) {
        val target = focusedItem
        if (!focusInRows || target == null) return@LaunchedEffect
        delay(HeroRotator.FOLLOW_DELAY_MS)
        followed = target
    }
    // The followed item is the one of the card at the time of focus: after a library refresh
    // (e.g. logos arrive) its new version is shown, found again by key.
    val heroItem = followed?.let { byKey[it.key] ?: it } ?: rotator.current
    val heroFade = if (followed != null) HeroRotator.FOLLOW_FADE_MS else rotator.fadeMs
    var lastBackdrop by remember { mutableStateOf<String?>(null) }
    // An item without a backdrop keeps the previous one instead of switching to the dark background.
    val backdropUrl = heroItem?.backdropUrl ?: lastBackdrop
    SideEffect { if (backdropUrl != null) lastBackdrop = backdropUrl }

    // --- Focus on entry ------------------------------------------------------------------
    val hasRows = rows.isNotEmpty()

    /**
     * Focus on the card [key]: its row is brought into view if it is not (the row scrolls horizontally
     * by itself, see [HomeRows]), then a few attempts. When done, [restoreKey] goes back to null, so a row
     * recomposed later does not scroll to this card again. [stillWanted] is rechecked before each
     * attempt: if the user has gone elsewhere in the meantime (Back, bar, menu), focus is not taken back.
     */
    suspend fun focusCard(key: String, stillWanted: () -> Boolean = { true }): Boolean {
        val (row, _) = HomeLogic.locate(currentModel, key) ?: return false
        restoreKey = key
        try {
            if (!stillWanted()) return false
            if (rowsState.layoutInfo.visibleItemsInfo.none { it.index == row }) rowsState.scrollToItem(row)
            repeat(ENTRY_FOCUS_TRIES) { attempt ->
                withFrameNanos { }
                if (!stillWanted()) return false
                if (restoreFocus.tryFocus()) return true
                if (attempt < ENTRY_FOCUS_TRIES - 1) delay(ENTRY_FOCUS_RETRY_MS)
            }
            return false
        } finally {
            restoreKey = null
        }
    }

    LaunchedEffect(shownSection, hasRows) {
        if (entryFocusDone || shownSection != Section.HOME || !hasRows) return@LaunchedEffect
        withFrameNanos { }
        delay(ENTRY_FOCUS_DELAY_MS)
        // Saved card; if it is gone, the first card of the first row ([HomeLogic.relocate]).
        val target = HomeLogic.relocate(currentModel, entryKey)
        val wanted = { shownSection == Section.HOME && !menuOpen && !switcherOpen && !contentHasFocus }
        if (target == null || !focusCard(target, wanted)) {
            if (!wanted()) {
                entryFocusDone = true
                return@LaunchedEffect
            }
            // Last resort: column at the top and first card of the first row.
            rowsState.scrollToItem(0)
            repeat(ENTRY_FOCUS_TRIES) {
                withFrameNanos { }
                if (entryFocus.tryFocus()) {
                    entryFocusDone = true
                    return@LaunchedEffect
                }
                delay(ENTRY_FOCUS_RETRY_MS)
            }
        }
        entryFocusDone = true
    }

    // Without a source the only thing to do is to choose one: its button has the focus on entry, in every section.
    LaunchedEffect(shownSection, noSource) {
        if (!noSource || entryFocusDone) return@LaunchedEffect
        withFrameNanos { }
        delay(ENTRY_FOCUS_DELAY_MS)
        if (!menuOpen && !switcherOpen && !contentHasFocus) chooseSourceFocus.tryFocus()
        entryFocusDone = true
    }

    // --- Focus lost while navigating -----------------------------------------------------
    // A card can disappear while navigating (e.g. a title removed from Favorites): the focused card is
    // removed and focus is lost. It is brought back to the same card or to the first one ([HomeLogic.relocate]).
    // It is checked again when returning to the foreground.
    // The "Continue watching" cards are not in `rows`: their keys go into the effect's key.
    val continueKeys = remember(model) { model.continueWatching.map { it.itemKey } }
    LaunchedEffect(rows, continueKeys, resumed) {
        if (!resumed || !entryFocusDone || shownSection != Section.HOME || menuOpen || switcherOpen || !wasInRows) return@LaunchedEffect
        // Removed cards disappear at measure time: focus is checked on the next frame.
        withFrameNanos { }
        if (contentHasFocus || !wasInRows || menuOpen || switcherOpen) return@LaunchedEffect
        val target = HomeLogic.relocate(currentModel, homeFocusKey) ?: return@LaunchedEffect
        val wanted = { wasInRows && !menuOpen && !switcherOpen && !contentHasFocus && shownSection == Section.HOME }
        if (focusCard(target, wanted)) {
            homeFocusKey = target
        } else if (wanted()) {
            // No reachable card: focus on the tab, so there is always an active element (and the bar resets wasInRows).
            selectedTabFocus.tryFocus()
        }
    }

    fun focusTabLater() {
        scope.launch {
            withFrameNanos { }
            selectedTabFocus.tryFocus()
        }
    }

    fun closeMenu() {
        menuOpen = false
        scope.launch {
            withFrameNanos { }
            // The first focusable element of the bar is the menu button.
            if (!barFocus.tryFocus()) selectedTabFocus.tryFocus()
        }
    }

    fun openSwitcher() {
        wasInRows = false
        switcherOpen = true
    }

    /** Back to the avatar, the button of the switcher. */
    fun closeSwitcher() {
        switcherOpen = false
        scope.launch {
            withFrameNanos { }
            if (!avatarFocus.tryFocus()) selectedTabFocus.tryFocus()
        }
    }

    // --- Back ----------------------------------------------------------------------------
    // From the rows: to the tab, and rows back to the top.
    BackHandler(enabled = !panelOpen && section == Section.HOME && focusInRows) {
        selectedTabFocus.tryFocus()
        scope.launch { rowsState.scrollToItem(0) }
    }
    // MOVIES/TV SHOWS section: from the content to the tab (if the catalog does not already handle it), from the tab to HOME.
    // In HOME with focus on the bar no handler is active: Back closes the app.
    BackHandler(enabled = !panelOpen && section != Section.HOME) {
        if (contentHasFocus) {
            selectedTabFocus.tryFocus()
        } else {
            entryFocusDone = true
            section = Section.HOME
            focusTabLater()
        }
    }

    // --- Catalog -------------------------------------------------------------------------
    val prefs = remember { ViewPrefs(context.applicationContext) }
    // Last known view, saved: when returning from a detail screen the right view is there from the first frame
    // (the DataStore arrives later) and focus restoration does not go through the grid.
    var movieViewSeen by rememberSaveable { mutableStateOf(CatalogView.GRID) }
    var showViewSeen by rememberSaveable { mutableStateOf(CatalogView.GRID) }
    val movieView by remember(prefs) { prefs.view(MediaType.MOVIE) }.collectAsState(initial = movieViewSeen)
    val showView by remember(prefs) { prefs.view(MediaType.SHOW) }.collectAsState(initial = showViewSeen)
    LaunchedEffect(movieView) { movieViewSeen = movieView }
    LaunchedEffect(showView) { showViewSeen = showView }
    val movieEntries = remember(movies) { CollectionGrouper.group(movies) }
    val showEntries = remember(shows) { CollectionGrouper.group(shows) }
    val openEntry: (GridEntry) -> Unit = { entry ->
        when (entry) {
            is GridEntry.Single -> onOpen(entry.item)
            is GridEntry.Collection -> onOpenCollection(entry.ref.id)
        }
    }

    val sectionEmpty = when (shownSection) {
        Section.HOME -> !hasRows
        Section.MOVIES -> movies.isEmpty()
        Section.SERIES -> shows.isEmpty()
    }
    val emptiedByHiding = when (shownSection) {
        Section.HOME -> movies.isEmpty() && shows.isEmpty() && (moviesAllHidden || showsAllHidden)
        Section.MOVIES -> moviesAllHidden
        Section.SERIES -> showsAllHidden
    }
    val emptyMessage: Int? = when {
        !sectionEmpty -> null
        status is ScanStatus.Scanning -> R.string.library_scanning
        emptiedByHiding -> R.string.library_all_hidden
        else -> R.string.library_empty
    }

    // Back from a page whose title was the only one of the section (hidden, say): nothing below can take focus.
    // Only on entering Home: later the focus is where the user took it.
    val emptyNow by rememberUpdatedState(sectionEmpty)
    LaunchedEffect(Unit) {
        if (noSource || (entryKey == null && movieFocusKey == null && showFocusKey == null)) return@LaunchedEffect
        withFrameNanos { }
        delay(ENTRY_FOCUS_DELAY_MS)
        if (emptyNow && !keyPressed[0] && !menuOpen && !switcherOpen && !contentHasFocus) selectedTabFocus.tryFocus()
    }

    FocusLabelHost(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) keyPressed[0] = true
                false
            },
    ) {
        if (homeVisible) {
            BackdropLayer(url = backdropUrl, scrim = ScrimStyle.Home, fadeMs = heroFade)
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 27.dp),
        ) {
            TopBar(
                selected = section,
                onSelect = {
                    // Whoever changes section has already taken control of focus.
                    if (it != section) entryFocusDone = true
                    section = it
                },
                onMenu = {
                    wasInRows = false
                    menuOpen = true
                },
                selectedTabFocus = selectedTabFocus,
                modifier = Modifier
                    .focusRequester(barFocus)
                    // Focus moved to the bar (up from the first row, Back, menu closed): no longer on the rows.
                    .onFocusChanged { if (it.hasFocus) wasInRows = false }
                    .padding(horizontal = 48.dp),
                status = { LibraryStatusLine(status = status, tmdb = tmdb, compact = true) },
                profile = { barModifier ->
                    ProfileButton(
                        profile = profile,
                        onClick = ::openSwitcher,
                        modifier = barModifier.focusRequester(avatarFocus),
                    )
                },
            )
            // The bar is [ChromeHeight] (36) tall inside the 44 dp band: keeps the content below at y 71.
            Spacer(Modifier.height(TopBandHeight - ChromeHeight))
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onFocusChanged { contentHasFocus = it.hasFocus },
            ) {
                when {
                    noSource -> NoSourceState(
                        profileName = profile?.name,
                        onOpenLibrary = onOpenLibrary,
                        upFocus = selectedTabFocus,
                        modifier = Modifier.focusRequester(chooseSourceFocus),
                    )
                    emptyMessage != null -> EmptyState(emptyMessage)
                    shownSection == Section.HOME -> Column(Modifier.fillMaxSize()) {
                        // Bar y 27–63, band to y 71; hero y 96-280; rows y 290-540 (docs/METADATA_PLAN.md §1.1).
                        Spacer(Modifier.height(25.dp))
                        HomeHero(
                            item = heroItem,
                            fadeMs = heroFade,
                            modifier = Modifier.fillMaxWidth().height(184.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        HomeRows(
                            model = model,
                            rows = rows,
                            listState = rowsState,
                            upFocus = selectedTabFocus,
                            entryFocus = entryFocus,
                            restoreFocus = restoreFocus,
                            restoreKey = restoreKey,
                            serverTiles = serverContinue,
                            untouched = { entryKey == null && !keyPressed[0] },
                            itemOf = { byKey[it] },
                            onCardFocused = { key, item ->
                                // On entry into the rows follow the focused card at once; the 400 ms delay
                                // applies only between one card and the next.
                                HeroRotator.followOnFocus(wasInRows, item)?.let { followed = it }
                                wasInRows = true
                                homeFocusKey = key
                                focusedItem = item
                            },
                            onOpen = onOpen,
                            onResume = onResume,
                            onMoveVertical = { key ->
                                focusCard(key, stillWanted = { shownSection == Section.HOME && !menuOpen && !switcherOpen && wasInRows })
                            },
                            modifier = Modifier.fillMaxWidth().height(250.dp),
                        )
                    }
                    shownSection == Section.MOVIES -> CatalogPane(
                        entries = movieEntries,
                        countLabel = catalogCountLabel(movieEntries, MediaType.MOVIE),
                        upFocus = selectedTabFocus,
                        onOpen = openEntry,
                        lastFocusedKey = movieFocusKey,
                        onFocusedKey = { movieFocusKey = it },
                        view = movieView,
                        onViewChange = { v -> scope.launch { prefs.set(MediaType.MOVIE, v) } },
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> CatalogPane(
                        entries = showEntries,
                        countLabel = catalogCountLabel(showEntries, MediaType.SHOW),
                        upFocus = selectedTabFocus,
                        onOpen = openEntry,
                        lastFocusedKey = showFocusKey,
                        onFocusedKey = { showFocusKey = it },
                        view = showView,
                        onViewChange = { v -> scope.launch { prefs.set(MediaType.SHOW, v) } },
                        favoriteKeys = favoriteShowKeys,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        SideMenu(
            visible = menuOpen,
            profile = profile,
            updateAvailable = updateAvailable,
            onDismiss = { closeMenu() },
            onAction = { action ->
                if (action == MenuAction.PROFILE) {
                    // Not closeMenu(): its focus on the bar would compete with the switcher's.
                    menuOpen = false
                    openSwitcher()
                } else {
                    closeMenu()
                    onMenuAction(action)
                }
            },
        )
        ProfileSwitcher(
            visible = switcherOpen,
            profiles = profiles,
            active = active,
            onDismiss = { closeSwitcher() },
            onProfile = {
                if (it.id == active.key) {
                    closeSwitcher()
                } else {
                    switcherOpen = false
                    onSwitchProfile(Active.User(it))
                }
            },
            onGuest = {
                if (active == Active.Guest) {
                    closeSwitcher()
                } else {
                    switcherOpen = false
                    onSwitchProfile(Active.Guest)
                }
            },
            onAdd = {
                switcherOpen = false
                onAddProfile()
            },
            onSettings = {
                switcherOpen = false
                onProfileSettings()
            },
        )
    }
}

/** The avatar at the right of the top bar; [TopBar] sets where the arrows go from it. */
@Composable
private fun ProfileButton(profile: Profile?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val name = profile?.name ?: stringResource(R.string.profiles_guest)
    FocusableCircle(
        size = ChromeHeight,
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = name },
        focusedScale = 1.05f,
    ) {
        ActiveAvatar(profile, ChromeHeight)
    }
}

@Composable
private fun EmptyState(@StringRes message: Int) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            stringResource(message),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 96.dp),
        )
    }
}

/** No source: what to do, and the button that leads there. [profileName] null = the guest. */
@Composable
private fun NoSourceState(
    profileName: String?,
    onOpenLibrary: () -> Unit,
    upFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 96.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.home_no_source_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            if (profileName == null) {
                stringResource(R.string.home_no_source_body_guest)
            } else {
                stringResource(R.string.home_no_source_body, profileName)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        PillButton(
            text = stringResource(R.string.home_open_library),
            icon = null,
            onClick = onOpenLibrary,
            modifier = modifier.focusProperties { up = upFocus },
        )
    }
}

/** True with the screen in the foreground (RESUMED): outside it, the rotator stops. */
@Composable
private fun rememberResumed(): Boolean {
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) {
        mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return resumed
}

private fun FocusRequester.tryFocus(): Boolean = runCatching { requestFocus() }.getOrDefault(false)
