@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.library

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.AlphaIndex
import it.homecinema.tv.ui.catalog.CatalogView
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.ViewToggle
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.launch

private const val UI_TAG = "FilmUi"

/**
 * Catalog pane for MOVIES and TV SHOWS: list with A–Z index (docs/METADATA_PLAN.md §1.3), grid (§1.2) or
 * 16:9 tiles (docs/UI_DESIGN.md §A.3), according to [view]. It goes below the top bar and takes the full width;
 * [entries] already sorted by `sortKey` (output of `CollectionGrouper.group`). [countLabel]: see [catalogCountLabel].
 *
 * Focus and keys:
 * - [upFocus] is the selected tab: up from the first row, up from the toggle, Back (which also brings
 *   the active view back to the top).
 * - MENU key: switches to the next view ([onViewChange] with `view.next()`) and puts focus back
 *   on the same item in the new view.
 * - [lastFocusedKey]/[onFocusedKey]: key of the last focused item, kept by the caller.
 *   After OK on an item ([onOpen]), on return (state saved with `SaveableStateProvider`) that
 *   item takes focus again on its own, looked up by key in the list (a single key → index map
 *   for list, grid and tiles). A fresh composition (e.g. a tab change) does NOT steal focus from the tab.
 */
@Composable
fun CatalogPane(
    entries: List<GridEntry>,
    countLabel: String,
    upFocus: FocusRequester,
    onOpen: (GridEntry) -> Unit,
    lastFocusedKey: String?,
    onFocusedKey: (String) -> Unit,
    view: CatalogView,
    onViewChange: (CatalogView) -> Unit,
    modifier: Modifier = Modifier,
    favoriteKeys: Set<String> = emptySet(),
) {
    // Only single items can be favorites; collections never are.
    val isFavorite: (GridEntry) -> Boolean = { e -> e is GridEntry.Single && e.key in favoriteKeys }
    val keyIndex = remember(entries) { indexByKey(entries) }
    val alphaIndex = remember(entries) { AlphaIndex.build(entries) }
    val wideLayout = remember(entries) { WideLayouts.of(entries) }
    val gridState = rememberLazyGridState()
    val wideState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val toggle = remember { FocusRequester() }
    val restore = remember { FocusRequester() }
    // Read only inside lambdas and children: so a remote-control step does not recompose the whole pane.
    val focusedKey = rememberSaveable { mutableStateOf(lastFocusedKey) }
    val toggleFocused = remember { mutableStateOf(false) }
    // Item to give focus back to, and the pending request (OK on an item, MENU key).
    var restoreKey by rememberSaveable { mutableStateOf<String?>(null) }
    var restorePending by rememberSaveable { mutableStateOf(false) }
    // Where that item was: if it is gone (hidden, say), focus goes to the one now in its place.
    var restoreAt by rememberSaveable { mutableIntStateOf(0) }
    // Keys pressed here: on release we act only if the press was ours too.
    val pressed = remember { BooleanArray(2) }

    val restoreIndex = restoreIndexOf(restoreKey, restorePending, keyIndex, restoreAt)

    // Real coverage of the tiles, one line per layout.
    LaunchedEffect(wideLayout) {
        val section = entries.firstNotNullOfOrNull { (it as? GridEntry.Single)?.item?.type } ?: MediaType.MOVIE
        Log.i(UI_TAG, "wide eligible ${wideLayout.wideCount}/${entries.size} ${section.name.lowercase()}")
    }

    val onEntryFocused: (GridEntry) -> Unit = { entry ->
        focusedKey.value = entry.key
        restorePending = false
        onFocusedKey(entry.key)
    }
    val open: (GridEntry) -> Unit = { entry ->
        restoreKey = entry.key
        restoreAt = keyIndex[entry.key] ?: 0
        restorePending = true
        onOpen(entry)
    }

    LaunchedEffect(restorePending, view) {
        if (!restorePending || restoreIndex < 0) return@LaunchedEffect
        when (view) {
            CatalogView.LIST -> listState.revealItem(restoreIndex)
            CatalogView.GRID -> gridState.revealItem(restoreIndex)
            CatalogView.WIDE -> wideState.revealItem(restoreIndex)
        }
    }
    InitialFocus(restore, key = view, enabled = restorePending)

    Box(
        modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                val slot = when (event.key) {
                    Key.Menu -> 0
                    Key.Back -> 1
                    else -> return@onPreviewKeyEvent false
                }
                when (event.type) {
                    KeyEventType.KeyDown -> pressed[slot] = true
                    KeyEventType.KeyUp -> if (pressed[slot]) {
                        pressed[slot] = false
                        if (slot == 0) {
                            if (!toggleFocused.value) {
                                restoreKey = focusedKey.value
                                restoreAt = focusedKey.value?.let { keyIndex[it] } ?: 0
                                restorePending = true
                            }
                            onViewChange(view.next())
                        } else {
                            // Only the active view: a state that was never drawn would wait for the first layout.
                            scope.launch {
                                when (view) {
                                    CatalogView.LIST -> listState.scrollToItem(0)
                                    CatalogView.GRID -> gridState.scrollToItem(0)
                                    CatalogView.WIDE -> wideState.scrollToItem(0)
                                }
                            }
                            runCatching { upFocus.requestFocus() }
                        }
                    }
                }
                true
            },
    ) {
        when (view) {
            CatalogView.LIST -> LibraryList(
                entries = entries,
                index = alphaIndex,
                state = listState,
                countLabel = countLabel,
                onOpen = open,
                onFocused = onEntryFocused,
                upFocus = upFocus,
                restore = restore,
                isFavorite = isFavorite,
                initialIndex = restoreIndex.takeIf { it >= 0 && restorePending }
                    ?: Snapshot.withoutReadObservation { focusedKey.value?.let { keyIndex[it] } }
                    ?: 0,
            )
            CatalogView.GRID -> Column(Modifier.fillMaxSize()) {
                PaneHeader(countLabel, entries, keyIndex, focusedKey)
                LibraryGrid(
                    entries = entries,
                    state = gridState,
                    onOpen = open,
                    onFocused = onEntryFocused,
                    upFocus = upFocus,
                    toggleFocus = toggle,
                    isToggleFocused = { toggleFocused.value },
                    restore = restore,
                    restoreIndex = restoreIndex,
                    isFavorite = isFavorite,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
            CatalogView.WIDE -> Column(Modifier.fillMaxSize()) {
                PaneHeader(countLabel, entries, keyIndex, focusedKey)
                WideGrid(
                    layout = wideLayout,
                    state = wideState,
                    onOpen = open,
                    onFocused = onEntryFocused,
                    upFocus = upFocus,
                    toggleFocus = toggle,
                    isToggleFocused = { toggleFocused.value },
                    restore = restore,
                    restoreIndex = restoreIndex,
                    isFavorite = isFavorite,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .height(PANE_HEADER_HEIGHT)
                .padding(top = 8.dp, end = 48.dp),
            contentAlignment = Alignment.Center,
        ) {
            ViewToggle(
                view = view,
                onViewChange = onViewChange,
                modifier = Modifier
                    .focusRequester(toggle)
                    .focusProperties { up = upFocus }
                    .onFocusChanged {
                        toggleFocused.value = it.isFocused
                        if (it.isFocused) restorePending = false
                    },
            )
        }
    }
}

/** Header of the grid and tiles views: count and selected title; the toggle's space is kept free on the right. */
@Composable
private fun PaneHeader(
    countLabel: String,
    entries: List<GridEntry>,
    keyIndex: Map<String, Int>,
    focusedKey: MutableState<String?>,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(PANE_HEADER_HEIGHT)
            .padding(top = 8.dp, start = 48.dp, end = 48.dp + 120.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(countLabel, style = MaterialTheme.typography.labelLarge, color = Light, maxLines = 1)
        SelectedLabel { focusedKey.value?.let { k -> keyIndex[k]?.let(entries::getOrNull) } }
    }
}

/**
 * Index of the item to refocus: the list, grid and tiles share the same order as
 * `entries`, so [keyIndex] applies in every view.
 * Missing or unknown key with a request in progress ([pending]) → the item now at [at], where it was (the
 * last one if the list got shorter); no request → -1.
 */
internal fun restoreIndexOf(
    key: String?,
    pending: Boolean,
    keyIndex: Map<String, Int>,
    at: Int = 0,
): Int {
    val found = key?.let { keyIndex[it] }
    return found ?: if (pending) at.coerceIn(0, (keyIndex.size - 1).coerceAtLeast(0)) else -1
}

/** ", title (year)" of the selected item in the header; reads the selection only here. */
@Composable
internal fun SelectedLabel(selected: () -> GridEntry?) {
    val entry = selected() ?: return
    val title = entryTitle(entry)
    val year = (entry as? GridEntry.Single)?.item?.year
    val text = if (year != null) stringResource(R.string.catalog_title_year, title, year) else title
    Text(
        "  ·  $text",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Count for the header: movies (including those inside collections), shows, collections. */
internal data class CatalogCount(val movies: Int, val shows: Int, val collections: Int) {
    companion object {
        fun of(entries: List<GridEntry>): CatalogCount {
            var movies = 0
            var shows = 0
            var collections = 0
            for (e in entries) {
                when (e) {
                    is GridEntry.Single -> if (e.item.type == MediaType.SHOW) shows++ else movies++
                    is GridEntry.Collection -> {
                        collections++
                        movies += e.members.size
                    }
                }
            }
            return CatalogCount(movies, shows, collections)
        }
    }
}

/**
 * Counter text for [CatalogPane]: "22 movies", "41 movies and 1 collection", "22 shows".
 * Movies grouped into collections are counted too.
 */
@Composable
fun catalogCountLabel(entries: List<GridEntry>, type: MediaType): String {
    val count = remember(entries) { CatalogCount.of(entries) }
    return when (type) {
        MediaType.SHOW -> pluralStringResource(R.plurals.catalog_shows, count.shows, count.shows)
        MediaType.MOVIE -> {
            val movies = pluralStringResource(R.plurals.catalog_movies, count.movies, count.movies)
            if (count.collections == 0) {
                movies
            } else {
                val collections = pluralStringResource(R.plurals.catalog_collections, count.collections, count.collections)
                stringResource(R.string.catalog_movies_and_collections, movies, collections)
            }
        }
    }
}

/** Title to show: for collections without a name, "<first movie> Collection". */
@Composable
internal fun entryTitle(entry: GridEntry): String = when (entry) {
    is GridEntry.Single -> entry.item.title
    is GridEntry.Collection -> collectionName(entry)
}

@Composable
internal fun collectionName(entry: GridEntry.Collection): String {
    val name = entry.ref.name
    if (name.isNotBlank()) return name
    return stringResource(R.string.catalog_collection_fallback, entry.members.firstOrNull()?.title.orEmpty())
}

/** Text on the right of the list rows: year, "3 movies" (collection) or "3 seasons" (show). */
@Composable
internal fun entryDetail(entry: GridEntry): String = when (entry) {
    is GridEntry.Collection -> pluralStringResource(R.plurals.catalog_movies, entry.members.size, entry.members.size)
    is GridEntry.Single -> {
        val seasons = entry.item.seasonCount
        if (entry.item.type == MediaType.SHOW && seasons != null && seasons > 0) {
            pluralStringResource(R.plurals.catalog_seasons, seasons, seasons)
        } else {
            entry.item.year?.toString().orEmpty()
        }
    }
}

/** Poster of the grid card (`w342`); for collections, the collection's or the first movie's. */
internal fun gridPosterOf(entry: GridEntry): String? = when (entry) {
    is GridEntry.Single -> entry.item.posterUrl
    is GridEntry.Collection -> entry.posterUrl ?: entry.members.firstOrNull()?.posterUrl
}

/** Large poster of the list (`w500`), with fallbacks. */
internal fun largePosterOf(entry: GridEntry): String? = when (entry) {
    is GridEntry.Single -> entry.item.posterLargeUrl ?: entry.item.posterUrl
    is GridEntry.Collection -> entry.posterUrl ?: entry.members.firstOrNull()?.posterLargeUrl
}

/** Small backdrop for [it.homecinema.tv.ui.components.SoftBackdrop]; collections: the first movie that has one. */
internal fun backdropOf(entry: GridEntry): String? = when (entry) {
    is GridEntry.Single -> entry.item.backdropSmallUrl ?: entry.item.backdropUrl
    is GridEntry.Collection -> entry.members.firstNotNullOfOrNull { it.backdropSmallUrl ?: it.backdropUrl }
}

internal fun indexByKey(entries: List<GridEntry>): Map<String, Int> {
    val map = HashMap<String, Int>(entries.size * 2)
    entries.forEachIndexed { i, e -> map[e.key] = i }
    return map
}

/** Brings item [index] into view if it is not visible (without animation). */
internal suspend fun LazyGridState.revealItem(index: Int) {
    if (layoutInfo.visibleItemsInfo.none { it.index == index }) scrollToItem(index)
}

internal suspend fun LazyListState.revealItem(index: Int) {
    if (layoutInfo.visibleItemsInfo.none { it.index == index }) scrollToItem(index)
}
