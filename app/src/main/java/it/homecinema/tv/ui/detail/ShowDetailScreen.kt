package it.homecinema.tv.ui.detail

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.ShowDetailModel
import it.homecinema.tv.ui.components.BackdropLayer
import it.homecinema.tv.ui.components.FocusLabelHost
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MetaLine
import it.homecinema.tv.ui.components.RoundIconButton
import it.homecinema.tv.ui.components.ScrimStyle
import it.homecinema.tv.ui.components.TitleLogo
import it.homecinema.tv.ui.theme.ChromeHeight
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.user.model.MediaRef

/** Duration of the crossfade between the show overview and the episode overview. */
private const val OVERVIEW_FADE_MS = 150

/**
 * Page B slide for the show: the cast is the only content of page B (the button row and its spacer moved
 * to the top right), so the slide is shorter than [PAGE_SHIFT] (300 dp) and the cast ends at the same y as
 * the movie cast. Literal 224 dp: recheck it if the movie column (button height, spacers) changes.
 */
private val SHOW_PAGE_SHIFT = 224.dp

/** Height of a 3-line overview: 3 x 22 sp (`bodyLarge` line height) = 66 dp; update if that line height changes. */
private val OVERVIEW_3_LINES = 66.dp

/**
 * Show detail screen (docs/METADATA_PLAN.md §1.5). Page A: logo 380x110, data row, overview (with focus on
 * an episode: "S1 E3 · Title" + the episode overview), season tabs, episode row. Page B (down from
 * the episodes): the cast. Top right: bookmark (favorite), check (show watched/unwatched) and "...".
 * Focus: enters on the starting episode (`startEpisodeKey` in `startSeason`); up from the episodes =
 * season tab; down from the tabs = starting episode if it is in that season, otherwise the
 * first one; down from the episodes = page B; up from the tabs = the bookmark. OK on an episode = [onPlayEpisode];
 * MENU or long press = episode panel. Back: closes the panels, otherwise FilmApp handles it.
 */
@Composable
internal fun ShowDetailScreen(
    model: ShowDetailModel?,
    refresh: MetadataRefreshUi,
    onRefreshMetadata: () -> Unit,
    onOptionsClosed: () -> Unit,
    fix: FixMetadataUi,
    /** Confirmed: hide this title and leave the page. */
    onHide: () -> Unit,
    /** The page took the place of one merged by a change asked there: it starts on "...". */
    startOnOptions: Boolean,
    onStartedOnOptions: () -> Unit,
    onPlayEpisode: (EpisodeUi, startMs: Long) -> Unit,
    onPlayFromStart: (EpisodeUi) -> Unit,
    onToggleFavorite: () -> Unit,
    onSetWatched: (List<MediaRef>, Boolean) -> Unit,
    onSeasonShown: (Int) -> Unit,
) {
    val fmt = rememberFormatStrings()
    if (model == null) {
        UnavailableContent()
        return
    }
    val item = model.item
    var selectedSeason by rememberSaveable(item.key) { mutableIntStateOf(model.startSeason) }
    // When returning to the screen (e.g. from the player after an episode change) the season goes back
    // to that of the starting episode if it changed; while the screen stays open, the season being browsed is not reset.
    var seenStartKey by rememberSaveable(item.key) { mutableStateOf(model.startEpisodeKey) }
    remember {
        if (seenStartKey != model.startEpisodeKey) selectedSeason = model.startSeason
    }
    SideEffect { seenStartKey = model.startEpisodeKey }
    val season = DetailLogic.seasonOrFirst(model.seasons, selectedSeason)
    val targetIndex = season?.let { DetailLogic.targetEpisodeIndex(it, model.startEpisodeKey) } ?: 0
    val hasEpisodes = season != null && season.episodes.isNotEmpty()
    LaunchedEffect(season?.number) { season?.let { onSeasonShown(it.number) } }

    val moreFocus = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    val targetFocus = remember { FocusRequester() }
    val episodesFocus = remember { FocusRequester() }
    val favFocus = remember { FocusRequester() }
    val castFocus = remember { FocusRequester() }
    val checkFocus = remember { FocusRequester() }

    var focusedEpisode by remember { mutableStateOf<EpisodeUi?>(null) }
    var tabsFocused by remember { mutableStateOf(false) }
    var pageBFocused by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var fixing by remember { mutableStateOf(false) }
    var hiding by remember { mutableStateOf(false) }
    val onOptions = remember { startOnOptions }
    var episodePanelOpen by remember { mutableStateOf(false) }
    var panelEpisode by remember { mutableStateOf<EpisodeUi?>(null) }
    val page by animateFloatAsState(
        targetValue = if (pageBFocused) 1f else 0f,
        animationSpec = tween(PAGE_ANIM_MS),
        label = "showPage",
    )
    val allRefs = remember(model.seasons) { DetailLogic.allEpisodeRefs(model.seasons) }
    val hasCast = model.cast.isNotEmpty()

    // One scroll state per season, starting at the starting episode: it is already composed
    // when it receives focus (entering the screen and down from the tabs).
    val rowState = key(season?.number) { rememberLazyListState(initialFirstVisibleItemIndex = targetIndex) }
    // With focus on the tabs, the destination episode must be composed (down = there).
    LaunchedEffect(tabsFocused, season?.number, targetIndex) {
        if (tabsFocused && rowState.layoutInfo.visibleItemsInfo.none { it.index == targetIndex }) {
            rowState.scrollToItem(targetIndex)
        }
    }

    InitialFocus(
        if (onOptions) moreFocus else if (hasEpisodes) targetFocus else favFocus,
        reset = !hasEpisodes && !onOptions,
    )
    LaunchedEffect(Unit) { if (onOptions) onStartedOnOptions() }

    // Down from the top-right buttons: the season tabs, else the cast, else nowhere.
    val topDown = when {
        season != null -> tabFocus
        hasCast -> castFocus
        else -> FocusRequester.Cancel
    }
    val belowEpisodes = if (hasCast) castFocus else FocusRequester.Cancel

    fun closeMore() {
        // The outcome of a refresh has been read.
        onOptionsClosed()
        moreOpen = false
        runCatching { moreFocus.requestFocus() }
    }

    fun closeEpisodePanel() {
        episodePanelOpen = false
        runCatching { episodesFocus.requestFocus() }
    }

    FocusLabelHost(Modifier.fillMaxSize().background(Dark)) {
        BackdropLayer(url = item.backdropUrl, scrim = ScrimStyle.Detail)
        if (item.backdropUrl == null) NoBackdropGradient()

        Column(
            Modifier
                .fillMaxWidth()
                .wrapContentHeight(align = Alignment.Top, unbounded = true)
                .padding(top = 158.dp)
                .graphicsLayer { translationY = -SHOW_PAGE_SHIFT.toPx() * page },
        ) {
            // --- Page A ---
            Column(Modifier.graphicsLayer { alpha = 1f - page }) {
                val localSeasons = model.seasons.count { it.number > 0 }
                MetaLine(
                    parts = buildList {
                        if (localSeasons > 0) {
                            add(pluralStringResource(R.plurals.detail_season_count, localSeasons, localSeasons))
                        }
                        addAll(item.genres.filter { it.isNotBlank() }.take(DetailLogic.MAX_GENRES))
                    },
                    badge = model.certification,
                    modifier = Modifier.padding(start = SAFE_H),
                )
                Spacer(Modifier.height(12.dp))
                Box(Modifier.padding(start = SAFE_H).width(560.dp).height(OVERVIEW_3_LINES)) {
                    Crossfade(
                        targetState = focusedEpisode,
                        animationSpec = tween(OVERVIEW_FADE_MS),
                        label = "overview",
                    ) { ep ->
                        if (ep == null) {
                            Text(
                                model.overview.orEmpty(),
                                style = MaterialTheme.typography.bodyLarge,
                                color = Light,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Column {
                                Text(
                                    DetailLogic.episodeHeadline(ep, fmt),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Light,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    ep.overview.orEmpty(),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = Light,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(34.dp))
                if (season != null) {
                    SeasonTabs(
                        seasons = model.seasons,
                        selected = season.number,
                        onSelect = { selectedSeason = it },
                        selectedFocus = tabFocus,
                        upFocus = favFocus,
                        downFocus = if (hasEpisodes) targetFocus else belowEpisodes,
                        onFocusInside = { tabsFocused = it },
                    )
                    Spacer(Modifier.height(6.dp))
                    EpisodeRow(
                        season = season,
                        state = rowState,
                        fallbackImageUrl = item.backdropSmallUrl ?: item.backdropUrl,
                        targetIndex = targetIndex,
                        targetFocus = targetFocus,
                        rowFocus = episodesFocus,
                        upFocus = tabFocus,
                        downFocus = belowEpisodes,
                        onFocusEpisode = { focusedEpisode = it },
                        onClick = { ep -> onPlayEpisode(ep, DetailLogic.episodeStartMs(ep)) },
                        onMenu = { ep ->
                            panelEpisode = ep
                            episodePanelOpen = true
                        },
                    )
                }
            }

            // --- Page B: the cast --- (below the screen edge until it gets focus)
            Spacer(Modifier.height(24.dp))
            Column(Modifier.onFocusChanged { pageBFocused = it.hasFocus }) {
                if (hasCast) {
                    CastSection(
                        cast = model.cast,
                        rowFocus = castFocus,
                        upFocus = if (hasEpisodes) episodesFocus else if (season != null) tabFocus else favFocus,
                        onFocusInside = {},
                    )
                }
            }
        }

        TitleLogo(
            logoUrl = item.logoUrl,
            title = item.title,
            maxWidth = 380.dp,
            maxHeight = 110.dp,
            modifier = Modifier.padding(start = SAFE_H, top = 32.dp),
        )
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = 27.dp, end = SAFE_H),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RoundIconButton(
                icon = if (model.isFavorite) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark,
                contentDescription = stringResource(
                    if (model.isFavorite) R.string.detail_favorite_remove else R.string.detail_favorite_add,
                ),
                onClick = onToggleFavorite,
                size = ChromeHeight,
                modifier = Modifier
                    .focusRequester(favFocus)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = topDown
                        left = FocusRequester.Cancel
                        right = checkFocus
                    },
            )
            RoundIconButton(
                icon = DetailLogic.showWatchedIcon(model.allWatched),
                contentDescription = stringResource(
                    if (model.allWatched) R.string.detail_show_unwatched_label else R.string.detail_show_watched_label,
                ),
                onClick = { onSetWatched(allRefs, !model.allWatched) },
                size = ChromeHeight,
                modifier = Modifier
                    .focusRequester(checkFocus)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = topDown
                        left = favFocus
                        right = moreFocus
                    },
            )
            RoundIconButton(
                icon = R.drawable.ic_more_horiz,
                contentDescription = stringResource(R.string.detail_more),
                onClick = {
                    fixing = false
                    moreOpen = true
                },
                size = ChromeHeight,
                modifier = Modifier
                    .focusRequester(moreFocus)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = topDown
                        left = checkFocus
                        right = FocusRequester.Cancel
                    },
            )
        }

        ShowMorePanel(
            visible = moreOpen,
            allWatched = model.allWatched,
            fixing = fixing,
            onFixing = { fixing = it },
            fix = fix,
            onFixed = ::closeMore,
            refresh = refresh,
            onRefresh = onRefreshMetadata,
            onHide = { hiding = true },
            onDismiss = ::closeMore,
            onToggleShowWatched = {
                onSetWatched(allRefs, !model.allWatched)
                closeMore()
            },
        )
        if (hiding) {
            HideDialog(
                title = item.title,
                onConfirm = {
                    hiding = false
                    // Leaving this way does not close the panel.
                    onOptionsClosed()
                    onHide()
                },
                onCancel = { hiding = false },
            )
        }
        EpisodePanel(
            visible = episodePanelOpen,
            episode = panelEpisode,
            onDismiss = ::closeEpisodePanel,
            onPlayFromStart = { ep ->
                episodePanelOpen = false
                onPlayFromStart(ep)
            },
            onToggleWatched = { ep ->
                onSetWatched(listOf(ep.ref), !ep.watched)
                closeEpisodePanel()
            },
        )
    }
}
