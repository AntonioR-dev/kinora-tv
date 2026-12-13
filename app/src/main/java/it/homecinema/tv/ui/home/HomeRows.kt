@file:OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)

package it.homecinema.tv.ui.home

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.ContinueItem
import it.homecinema.tv.ui.catalog.HomeModel
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.catalog.WideArt
import it.homecinema.tv.ui.components.PosterCard
import it.homecinema.tv.ui.components.WideArtCard
import it.homecinema.tv.ui.components.WideCard
import it.homecinema.tv.ui.library.WideLayouts
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.launch

/**
 * Home rows in the order of docs/METADATA_PLAN.md §1.1; [id] goes into the card key (the same title can appear
 * in two rows) and is the row's key in the column.
 */
enum class HomeRowKind(val id: String, @StringRes val title: Int) {
    CONTINUE("cont", R.string.home_row_continue),
    MOVIES("mov", R.string.home_row_movies),
    SHOWS("show", R.string.home_row_shows),
    FAVORITES("fav", R.string.home_row_favorites),
}

/** Look of a row's cards: Continue watching, 16:9 tiles or vertical posters. */
enum class HomeRowStyle { CONTINUE, WIDE, POSTER }

/** Home row with its look and the titles in the order shown; for CONTINUE [items] is empty (the model is used instead). */
data class HomeRow(val kind: HomeRowKind, val style: HomeRowStyle, val items: List<CatalogItem>)

/** Pure logic of the Home (tested in `HomeLogicTest`). */
object HomeLogic {

    /** 16:9 tiles in the Home rows; with false the Home goes back to one row of posters per type. */
    const val WIDE_ROWS = true

    /**
     * Rows to show, with empty ones hidden. With [wide], Movies/TV Shows/Favorites are each a single row of
     * 16:9 tiles (backdrop with logo, cropped poster or title, see [WideLayouts.artOf]); without it,
     * a row of posters. The order stays the one of entry.
     */
    fun layout(model: HomeModel, wide: Boolean = WIDE_ROWS): List<HomeRow> = buildList {
        if (model.continueWatching.isNotEmpty()) add(HomeRow(HomeRowKind.CONTINUE, HomeRowStyle.CONTINUE, emptyList()))
        val style = if (wide) HomeRowStyle.WIDE else HomeRowStyle.POSTER
        fun section(kind: HomeRowKind, items: List<CatalogItem>) {
            if (items.isNotEmpty()) add(HomeRow(kind, style, items))
        }
        section(HomeRowKind.MOVIES, model.movies)
        section(HomeRowKind.SHOWS, model.shows)
        section(HomeRowKind.FAVORITES, model.favorites)
    }

    /** Kinds of the rows to show (see [layout]). */
    fun rows(model: HomeModel): List<HomeRowKind> = layout(model).map { it.kind }

    /** Key of a card: row + item ("fav/m:12"); for Continue watching, the item (movie or show) key. */
    fun cardKey(row: HomeRowKind, itemKey: String): String = "${row.id}/$itemKey"

    /** Keys of the cards of a [layout] row, in the order shown. */
    fun cardKeys(model: HomeModel, row: HomeRow): List<String> = when (row.style) {
        HomeRowStyle.CONTINUE -> model.continueWatching.map { cardKey(row.kind, it.itemKey) }
        else -> row.items.map { cardKey(row.kind, it.key) }
    }

    /** Position (row, card) of the card with key [key] among the visible rows; null if it is gone. */
    fun locate(model: HomeModel, key: String?): Pair<Int, Int>? {
        if (key == null) return null
        layout(model).forEachIndexed { r, row ->
            val c = cardKeys(model, row).indexOf(key)
            if (c >= 0) return r to c
        }
        return null
    }

    /**
     * Card to move focus back to when the card [staleKey] may no longer exist (e.g. the title disappeared
     * from Favorites): the same key if it is still there, otherwise the first card of the first row; null without rows.
     */
    fun relocate(model: HomeModel, staleKey: String?): String? {
        val rows = layout(model)
        if (rows.isEmpty()) return null
        if (staleKey != null && locate(model, staleKey) != null) return staleKey
        // Every layout row has at least one card.
        return cardKeys(model, rows.first()).firstOrNull()
    }

    /**
     * Data row of the hero: year, first genre, then runtime (movie) or number of local seasons (show).
     * [seasons] produces the plural text ("3 seasons").
     */
    fun heroMetaParts(item: CatalogItem, runtime: (Int) -> String, seasons: (Int) -> String): List<String> = buildList {
        item.year?.let { add(it.toString()) }
        item.genres.firstOrNull { it.isNotBlank() }?.let { add(it) }
        when (item.type) {
            MediaType.MOVIE -> item.runtimeMin?.takeIf { it > 0 }?.let { add(runtime(it)) }
            MediaType.SHOW -> item.seasonCount?.takeIf { it > 0 }?.let { add(seasons(it)) }
        }
    }
}

private val POSTER_WIDTH = 112.dp
private val POSTER_HEIGHT = 168.dp
private val WIDE_WIDTH = 208.dp
private const val ROW_SCROLL_MS = 250
/** Space below a row of tiles: title 28 + 4 + tile 111 + 14 = 157 dp. */
private val WIDE_ROW_BOTTOM = 14.dp
private const val UI_TAG = "FilmUi"

/** The column does not scroll by itself when focus changes: [scrollRowToTop] scrolls it (whole row to the top). */
private val NoAutoScroll = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * Home rows ([HomeLogic.layout]) in a `LazyColumn` (250 dp tall in the caller). Each row has its own
 * `LazyListState` (saved); up/down between rows uses the geometric focus search (adjacent tile, no `focusRestorer`); the first row goes up to [upFocus] (the selected tab).
 * [entryFocus] goes to the first card of the first row, [restoreFocus] to the card with key [restoreKey]
 * (chosen by the caller: on entry or when the focused card changes row; the row brings it into view).
 * [onCardFocused] receives the card's key and the catalog item (for the backdrop that follows).
 */
@Composable
internal fun HomeRows(
    model: HomeModel,
    rows: List<HomeRow>,
    listState: LazyListState,
    upFocus: FocusRequester,
    entryFocus: FocusRequester,
    restoreFocus: FocusRequester,
    restoreKey: String?,
    itemOf: (String) -> CatalogItem?,
    onCardFocused: (key: String, item: CatalogItem?) -> Unit,
    onOpen: (CatalogItem) -> Unit,
    onResume: (ContinueItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    // Actual coverage of the tiles in the rows, one log line per model.
    LaunchedEffect(rows) {
        val shown = rows.filter { it.style != HomeRowStyle.CONTINUE }
        val wide = shown.filter { it.style == HomeRowStyle.WIDE }
            .sumOf { row -> row.items.count { WideLayouts.artOf(it) is WideArt.Backdrop } }
        Log.i(UI_TAG, "wide eligible $wide/${shown.sumOf { it.items.size }} home")
    }
    // The horizontal rows keep the normal scrolling towards the focused card.
    val rowSpec = LocalBringIntoViewSpec.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides NoAutoScroll) {
        LazyColumn(
            state = listState,
            modifier = modifier,
            // 250 - 157: even a last row of tiles can reach the top with scrollRowToTop.
            contentPadding = PaddingValues(bottom = 93.dp),
        ) {
            itemsIndexed(rows, key = { _, row -> row.kind.id }, contentType = { _, row -> row.style }) { index, row ->
                val first = index == 0
                Column(
                    Modifier
                        .fillMaxWidth()
                        .onFocusChanged { state ->
                            if (state.hasFocus) scope.launch { listState.scrollRowToTop(index) }
                        },
                ) {
                    Text(
                        stringResource(row.kind.title),
                        style = MaterialTheme.typography.titleLarge,
                        color = Light,
                        maxLines = 1,
                        modifier = Modifier
                            .padding(horizontal = 48.dp)
                            .height(28.dp),
                    )
                    val rowState = rememberLazyListState()
                    // Card to restore in this row but out of view (e.g. first card of a row that was
                    // scrolled): the row scrolls to it. If it is already in view, nothing is touched.
                    val rowKeys = remember(model, row) { HomeLogic.cardKeys(model, row) }
                    LaunchedEffect(restoreKey, rowKeys) {
                        val col = restoreKey?.let(rowKeys::indexOf) ?: -1
                        if (col < 0) return@LaunchedEffect
                        withFrameNanos { }
                        if (rowState.layoutInfo.visibleItemsInfo.none { it.index == col }) rowState.scrollToItem(col)
                    }
                    CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                        LazyRow(
                            state = rowState,
                            modifier = Modifier.fillMaxWidth(),
                            // Below the tiles, room for the 1.08 focus scale.
                            contentPadding = PaddingValues(
                                start = 48.dp,
                                end = 48.dp,
                                top = 4.dp,
                                bottom = if (row.style == HomeRowStyle.WIDE) WIDE_ROW_BOTTOM else 0.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            fun Modifier.cardFocus(position: Int, key: String): Modifier = this
                                .then(if (first) Modifier.focusProperties { up = upFocus } else Modifier)
                                .then(if (first && position == 0) Modifier.focusRequester(entryFocus) else Modifier)
                                .then(if (key == restoreKey) Modifier.focusRequester(restoreFocus) else Modifier)

                            when (row.style) {
                                HomeRowStyle.CONTINUE -> itemsIndexed(
                                    model.continueWatching,
                                    key = { _, c -> c.itemKey },
                                ) { position, c ->
                                    val key = HomeLogic.cardKey(row.kind, c.itemKey)
                                    ContinueCard(
                                        item = c,
                                        onResume = { onResume(c) },
                                        onOpen = { itemOf(c.itemKey)?.let(onOpen) },
                                        onFocused = { onCardFocused(key, itemOf(c.itemKey)) },
                                        modifier = Modifier.cardFocus(position, key),
                                    )
                                }
                                else -> itemsIndexed(
                                    row.items,
                                    key = { _, item -> item.key },
                                    contentType = { _, _ -> row.style },
                                ) { position, item ->
                                    val key = HomeLogic.cardKey(row.kind, item.key)
                                    if (row.style == HomeRowStyle.WIDE) {
                                        WideArtCard(
                                            title = item.title,
                                            art = WideLayouts.artOf(item),
                                            onClick = { onOpen(item) },
                                            onFocused = { onCardFocused(key, item) },
                                            modifier = Modifier.cardFocus(position, key),
                                        )
                                    } else {
                                        // Full poster (rows with WIDE_ROWS = false).
                                        HomePoster(
                                            item = item,
                                            onClick = { onOpen(item) },
                                            onFocused = { onCardFocused(key, item) },
                                            modifier = Modifier.cardFocus(position, key),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Brings row [index] to the top of the column in 250 ms (docs/METADATA_PLAN.md §1.1); if it is not laid out, scrolls without measuring. */
private suspend fun LazyListState.scrollRowToTop(index: Int) {
    val info = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (info == null) {
        animateScrollToItem(index)
        return
    }
    val delta = (info.offset - layoutInfo.viewportStartOffset).toFloat()
    if (delta != 0f) animateScrollBy(delta, tween(ROW_SCROLL_MS))
}

/** 112x168 poster with the title (1 line) and the year below. */
@Composable
private fun HomePoster(
    item: CatalogItem,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(Modifier.width(POSTER_WIDTH)) {
        PosterCard(
            title = item.title,
            onClick = onClick,
            imageUrl = item.posterUrl,
            width = POSTER_WIDTH,
            height = POSTER_HEIGHT,
            onFocused = onFocused,
            modifier = modifier,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            item.title,
            style = MaterialTheme.typography.titleSmall,
            color = Light,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            item.year?.toString().orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * Continue watching tile with a progress bar and, below it, "S1 E3 · Title" or the movie
 * title. OK and Play/Pause resume ([onResume]); MENU opens the detail screen ([onOpen]).
 */
@Composable
private fun ContinueCard(
    item: ContinueItem,
    onResume: () -> Unit,
    onOpen: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(Modifier.width(WIDE_WIDTH)) {
        WideCard(
            imageUrl = item.imageUrl,
            fallbackText = item.title,
            onClick = onResume,
            fraction = item.fraction,
            onFocused = onFocused,
            modifier = modifier.onPreviewKeyEvent { event ->
                val action = when (event.key) {
                    Key.MediaPlayPause, Key.MediaPlay -> onResume
                    Key.Menu -> onOpen
                    else -> return@onPreviewKeyEvent false
                }
                // Act on key down; the key-up is consumed so it does not reach anyone else.
                if (event.type == KeyEventType.KeyDown) action()
                true
            },
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (item.upNext) stringResource(R.string.home_next_episode, item.subtitle ?: "") else item.subtitle ?: item.title,
            style = MaterialTheme.typography.titleSmall,
            color = Light,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
