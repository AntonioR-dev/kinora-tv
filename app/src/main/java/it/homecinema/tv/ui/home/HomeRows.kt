@file:OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)

package it.homecinema.tv.ui.home

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import it.homecinema.tv.ui.components.WIDE_ART_WIDTH
import it.homecinema.tv.ui.components.WideCard
import it.homecinema.tv.ui.library.WideLayouts
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.CoroutineStart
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

/** What the rows do when the "Continue watching" titles change while Home is on screen. */
enum class ContinueChange { NONE, ROW_TO_START, COLUMN_AND_ROW_TO_START, FOCUS_FIRST }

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

    /**
     * With [serverTiles] (a server's titles can arrive in the row), else nothing is done. [untouched]: a fresh entry,
     * with no card to restore, and no key pressed yet: focus goes to the first tile. Afterwards nothing moves under
     * the focus.
     */
    fun continueChange(
        serverTiles: Boolean,
        untouched: Boolean,
        hasTiles: Boolean,
        inRows: Boolean,
        continueFocused: Boolean,
    ): ContinueChange = when {
        !serverTiles -> ContinueChange.NONE
        untouched && hasTiles && inRows -> ContinueChange.FOCUS_FIRST
        !inRows -> ContinueChange.COLUMN_AND_ROW_TO_START
        continueFocused -> ContinueChange.NONE
        else -> ContinueChange.ROW_TO_START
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
/** Space before the first card of a row (and after the last) and between cards. */
private val ROW_START_PAD = 48.dp
private val ROW_GAP = 20.dp
private const val VERTICAL_FOCUS_TRIES = 6
private const val ROW_SCROLL_MS = 250
/** Space below a row of tiles: title 28 + 4 + tile 111 + 14 = 157 dp. */
private val WIDE_ROW_BOTTOM = 14.dp
private const val UI_TAG = "FilmUi"

/** Width of every card of a row with this [style] (all cards in a row share it); used to compute positions by arithmetic. */
private fun cardWidth(style: HomeRowStyle) = when (style) {
    HomeRowStyle.CONTINUE -> WIDE_WIDTH
    HomeRowStyle.WIDE -> WIDE_ART_WIDTH
    HomeRowStyle.POSTER -> POSTER_WIDTH
}

/** State read outside composition by the key handlers and by [VerticalAwareSpec]. */
private class RowNav {
    /** True from an Up/Down move of ours until the next Left/Right: the destination row must not re-scroll. */
    var vertical = false
    /** An asynchronous Up/Down move is in progress. */
    var moving = false
    var widthPx = 0
    /** The rows (the LazyColumn) currently hold focus. */
    var inRows = false
    /** The row that holds focus, while [inRows]. */
    var focusedRow: HomeRowKind? = null
}

/** Platform scrolling towards the focused card, except after our own Up/Down moves: then only if the card is clipped. */
private class VerticalAwareSpec(
    private val base: BringIntoViewSpec,
    private val nav: RowNav,
    private val padPx: Float,
) : BringIntoViewSpec {
    override val scrollAnimationSpec get() = base.scrollAnimationSpec
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        if (nav.vertical) RowFocus.minimalScroll(offset, size, containerSize, padPx)
        else base.calculateScrollDistance(offset, size, containerSize)
}

private fun FocusRequester.tryFocusNow(): Boolean = runCatching { requestFocus() }.getOrDefault(false)

/** Registers a [FocusRequester] for the card [key] in [requesters] while the card is composed. */
@Composable
private fun rememberCardRequester(requesters: HashMap<String, FocusRequester>, key: String): FocusRequester {
    val requester = remember(key) { FocusRequester() }
    DisposableEffect(key) {
        requesters[key] = requester
        onDispose { if (requesters[key] === requester) requesters.remove(key) }
    }
    return requester
}

/** The column does not scroll by itself when focus changes: [scrollRowToTop] scrolls it (whole row to the top). */
private val NoAutoScroll = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * Home rows ([HomeLogic.layout]) in a `LazyColumn` (250 dp tall in the caller). Each row kind has its own
 * `LazyListState` (saved, hoisted here so it survives the row leaving the column). Up/down between rows is
 * handled by us (Apple TV style): the card of the destination row whose horizontal centre is closest to the
 * centre of the current card, computed from each row's own scroll ([RowFocus]); the destination row does not
 * re-scroll unless the card is clipped. Left/right stay with Compose. The first row goes up to [upFocus] (the selected tab).
 * [entryFocus] goes to the first card of the first row, [restoreFocus] to the card with key [restoreKey]
 * (chosen by the caller: on entry or when the focused card changes row; the row brings it into view).
 * [onMoveVertical] is the last resort of an Up/Down move whose destination card could not be focused (its row
 * was not composed): the caller brings the card with key `key` into view and focuses it.
 * [serverTiles] and [untouched]: see [HomeLogic.continueChange].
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
    onMoveVertical: suspend (key: String) -> Unit,
    serverTiles: Boolean,
    untouched: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val nav = remember { RowNav() }
    val requesters = remember { HashMap<String, FocusRequester>() }
    val rowStates = HomeRowKind.entries.associateWith { kind -> key(kind.id) { rememberLazyListState() } }
    val currentModel by rememberUpdatedState(model)
    val currentRows by rememberUpdatedState(rows)
    val currentMoveVertical by rememberUpdatedState(onMoveVertical)
    // Actual coverage of the tiles in the rows, one log line per model.
    LaunchedEffect(rows) {
        val shown = rows.filter { it.style != HomeRowStyle.CONTINUE }
        val wide = shown.filter { it.style == HomeRowStyle.WIDE }
            .sumOf { row -> row.items.count { WideLayouts.artOf(it) is WideArt.Backdrop } }
        Log.i(UI_TAG, "wide eligible $wide/${shown.sumOf { it.items.size }} home")
    }
    // The "Continue watching" titles can change while Home is on screen (what a server has to resume). Tiles are keyed
    // by title, so a focused one keeps focus; the lists also keep their first visible key, which would leave a new
    // first tile, or the new row, out of view.
    val continueKeys = model.continueWatching.map { it.itemKey }
    val shownContinueKeys = remember { arrayOf(continueKeys) }
    LaunchedEffect(continueKeys) {
        if (shownContinueKeys[0] == continueKeys) return@LaunchedEffect
        shownContinueKeys[0] = continueKeys
        val change = HomeLogic.continueChange(
            serverTiles = serverTiles,
            untouched = untouched(),
            hasTiles = continueKeys.isNotEmpty(),
            inRows = nav.inRows,
            continueFocused = nav.inRows && nav.focusedRow == HomeRowKind.CONTINUE,
        )
        if (change == ContinueChange.NONE) return@LaunchedEffect
        // Without waiting: a row that is not composed would hold a scrollToItem back.
        if (change != ContinueChange.ROW_TO_START) listState.requestScrollToItem(0)
        rowStates.getValue(HomeRowKind.CONTINUE).requestScrollToItem(0)
        if (change != ContinueChange.FOCUS_FIRST) return@LaunchedEffect
        val first = HomeLogic.cardKey(HomeRowKind.CONTINUE, continueKeys.first())
        repeat(VERTICAL_FOCUS_TRIES) {
            withFrameNanos { }
            if (!untouched() || requesters[first]?.tryFocusNow() == true) return@LaunchedEffect
        }
    }
    // The horizontal rows keep the normal scrolling towards the focused card.
    val platformSpec = LocalBringIntoViewSpec.current
    val rowSpec = remember(platformSpec, density) { VerticalAwareSpec(platformSpec, nav, with(density) { ROW_START_PAD.toPx() }) }

    /** Horizontal centres of the cards of [row] with the row's own scroll (works also if the row is not composed). */
    fun centersOf(row: HomeRow): List<RowFocus.RowItemCenter> {
        val st = rowStates.getValue(row.kind)
        val count = HomeLogic.cardKeys(currentModel, row).size
        return with(density) {
            RowFocus.rowItemCenters(
                count = count,
                firstIndex = st.firstVisibleItemIndex.coerceAtMost((count - 1).coerceAtLeast(0)),
                firstOffsetPx = st.firstVisibleItemScrollOffset,
                itemPx = cardWidth(row.style).toPx(),
                gapPx = ROW_GAP.toPx(),
                startPadPx = ROW_START_PAD.toPx(),
            )
        }
    }

    /** Key handler of every card: Up/Down between rows by centre proximity; true if consumed. */
    fun onCardKey(rowIndex: Int, position: Int, event: KeyEvent): Boolean {
        val down = when (event.key) {
            Key.DirectionDown -> true
            Key.DirectionUp -> false
            Key.DirectionLeft, Key.DirectionRight -> {
                if (event.type != KeyEventType.KeyDown) return false
                // The user moved on while an Up/Down move was still running: that move must not steal focus back.
                if (nav.moving) return true
                nav.vertical = false
                return false
            }
            else -> return false
        }
        if (event.type != KeyEventType.KeyDown) return nav.moving
        val allRows = currentRows
        if (!down && rowIndex == 0) return false // to the tab (up = upFocus)
        if (down && rowIndex == allRows.lastIndex) return false
        if (nav.moving) return true
        val destIndex = if (down) rowIndex + 1 else rowIndex - 1
        val destRow = allRows.getOrNull(destIndex) ?: return false
        val originCenter = centersOf(allRows[rowIndex]).getOrNull(position)?.centerX ?: return false
        // Only cards inside the 48 dp margins count as visible.
        val padPx = with(density) { ROW_START_PAD.toPx() }
        val idx = RowFocus.nearestIndexByCenter(originCenter, centersOf(destRow), padPx, nav.widthPx - padPx) ?: return false
        val targetKey = HomeLogic.cardKeys(currentModel, destRow).getOrNull(idx) ?: return false
        nav.vertical = true
        if (requesters[targetKey]?.tryFocusNow() == true) return true
        // The destination row is not composed (the column disposed it): make it compose, then focus.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            nav.moving = true
            try {
                val firstInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                if (firstInfo != null && destIndex == firstInfo.index - 1) {
                    // Scroll back by the part of the first row that is hidden, plus 1 px, so the row above composes.
                    listState.scrollBy((firstInfo.offset - listState.layoutInfo.viewportStartOffset) - 1f)
                }
                repeat(VERTICAL_FOCUS_TRIES) {
                    withFrameNanos { }
                    if (!nav.inRows) return@launch
                    if (requesters[targetKey]?.tryFocusNow() == true) return@launch
                }
                if (nav.inRows) currentMoveVertical(targetKey)
            } finally {
                nav.moving = false
            }
        }
        return true
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides NoAutoScroll) {
        LazyColumn(
            state = listState,
            modifier = modifier
                .onSizeChanged { nav.widthPx = it.width }
                .onFocusChanged { state ->
                    nav.inRows = state.hasFocus
                    // Entries from the tab or a detail screen use the platform scrolling.
                    if (!state.hasFocus) nav.vertical = false
                },
            // 250 - 157: even a last row of tiles can reach the top with scrollRowToTop.
            contentPadding = PaddingValues(bottom = 93.dp),
        ) {
            itemsIndexed(rows, key = { _, row -> row.kind.id }, contentType = { _, row -> row.style }) { index, row ->
                val first = index == 0
                Column(
                    Modifier
                        .fillMaxWidth()
                        .onFocusChanged { state ->
                            if (state.hasFocus) {
                                nav.focusedRow = row.kind
                                scope.launch { listState.scrollRowToTop(index) }
                            } else if (nav.focusedRow == row.kind) {
                                nav.focusedRow = null
                            }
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
                    val rowState = rowStates.getValue(row.kind)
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
                                start = ROW_START_PAD,
                                end = ROW_START_PAD,
                                top = 4.dp,
                                bottom = if (row.style == HomeRowStyle.WIDE) WIDE_ROW_BOTTOM else 0.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(ROW_GAP),
                        ) {
                            fun Modifier.cardFocus(position: Int, key: String, requester: FocusRequester): Modifier = this
                                .focusRequester(requester)
                                .onPreviewKeyEvent { onCardKey(index, position, it) }
                                .then(if (first) Modifier.focusProperties { up = upFocus } else Modifier)
                                .then(if (first && position == 0) Modifier.focusRequester(entryFocus) else Modifier)
                                .then(if (key == restoreKey) Modifier.focusRequester(restoreFocus) else Modifier)

                            when (row.style) {
                                HomeRowStyle.CONTINUE -> itemsIndexed(
                                    model.continueWatching,
                                    key = { _, c -> c.itemKey },
                                ) { position, c ->
                                    val key = HomeLogic.cardKey(row.kind, c.itemKey)
                                    val requester = rememberCardRequester(requesters, key)
                                    ContinueCard(
                                        item = c,
                                        onResume = { onResume(c) },
                                        onOpen = { itemOf(c.itemKey)?.let(onOpen) },
                                        onFocused = { onCardFocused(key, itemOf(c.itemKey)) },
                                        modifier = Modifier.cardFocus(position, key, requester),
                                    )
                                }
                                else -> itemsIndexed(
                                    row.items,
                                    key = { _, item -> item.key },
                                    contentType = { _, _ -> row.style },
                                ) { position, item ->
                                    val key = HomeLogic.cardKey(row.kind, item.key)
                                    val requester = rememberCardRequester(requesters, key)
                                    if (row.style == HomeRowStyle.WIDE) {
                                        WideArtCard(
                                            title = item.title,
                                            art = WideLayouts.artOf(item),
                                            onClick = { onOpen(item) },
                                            onFocused = { onCardFocused(key, item) },
                                            modifier = Modifier.cardFocus(position, key, requester),
                                        )
                                    } else {
                                        // Full poster (rows with WIDE_ROWS = false).
                                        HomePoster(
                                            item = item,
                                            onClick = { onOpen(item) },
                                            onFocused = { onCardFocused(key, item) },
                                            modifier = Modifier.cardFocus(position, key, requester),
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
 * Continue watching tile with a progress bar and, below it, the show or movie title and, for
 * episodes, "S1 E3 · Title". OK and Play/Pause resume ([onResume]); MENU opens the detail
 * screen ([onOpen]).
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
            item.title,
            style = MaterialTheme.typography.titleSmall,
            color = Light,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Movies keep the line empty, so that the row has the same height whatever is on screen.
        Text(
            if (item.upNext) stringResource(R.string.home_next_episode, item.subtitle.orEmpty()) else item.subtitle.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
