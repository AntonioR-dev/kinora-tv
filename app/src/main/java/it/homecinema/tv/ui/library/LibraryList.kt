@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.library

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.IndexEntry
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.CornerIconChip
import it.homecinema.tv.ui.components.SoftBackdrop
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Raised
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val BACKDROP_DELAY_MS = 250L
private const val POSTER_DELAY_MS = 120L
private const val POSTER_FADE_MS = 200
private val POSTER_WIDTH = 280.dp
private val POSTER_HEIGHT = 420.dp
private val ROW_HEIGHT = 44.dp

/** Height of the strip at the top of the pane (counter and toggle). */
internal val PANE_HEADER_HEIGHT = 44.dp

/**
 * List view (docs/METADATA_PLAN.md §1.3): soft backdrop and large poster of the selected item, a
 * central list with 44 dp rows and the A–Z index on the right ([index] from `AlphaIndex.build(entries)`).
 *
 * Focus: entering the list (down from the tab, left from the index) returns to the selected row;
 * right = current letter; up/down in the index jump to the first entry of the letter (without
 * animation); OK or left from the index = that entry; up from the first row = [upFocus].
 * [restore] is attached to the selected row (initially [initialIndex]) and is used to restore focus.
 */
@Composable
fun LibraryList(
    entries: List<GridEntry>,
    index: List<IndexEntry>,
    state: LazyListState,
    countLabel: String,
    onOpen: (GridEntry) -> Unit,
    onFocused: (GridEntry) -> Unit,
    modifier: Modifier = Modifier,
    upFocus: FocusRequester? = null,
    restore: FocusRequester = remember { FocusRequester() },
    initialIndex: Int = 0,
    isFavorite: (GridEntry) -> Boolean = { false },
) {
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableIntStateOf(initialIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))) }
    // The last row can disappear (a title hidden): the one before takes its place.
    LaunchedEffect(entries.size) {
        if (selected > entries.lastIndex) selected = entries.lastIndex.coerceAtLeast(0)
    }
    val selectedEntry: () -> GridEntry? = { entries.getOrNull(selected) }

    Box(modifier.fillMaxSize()) {
        SelectionBackdrop(selectedEntry)
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(48.dp + POSTER_WIDTH).fillMaxHeight(), contentAlignment = Alignment.TopEnd) {
                LargePoster(
                    selected = selectedEntry,
                    isFavorite = isFavorite,
                    modifier = Modifier
                        .padding(top = 16.dp)
                        .size(POSTER_WIDTH, POSTER_HEIGHT),
                )
            }
            Spacer(Modifier.width(32.dp))
            Column(Modifier.width(460.dp).fillMaxHeight()) {
                Box(Modifier.height(PANE_HEADER_HEIGHT).padding(top = 8.dp, start = 16.dp), contentAlignment = Alignment.CenterStart) {
                    Text(countLabel, style = MaterialTheme.typography.labelLarge, color = Light)
                }
                LazyColumn(
                    state = state,
                    modifier = Modifier
                        .fillMaxSize()
                        .focusProperties {
                            onEnter = {
                                if (requestedFocusDirection != FocusDirection.Enter) {
                                    runCatching { restore.requestFocus(FocusDirection.Enter) }
                                }
                            }
                        }
                        .focusGroup(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
                ) {
                    itemsIndexed(entries, key = { _, e -> e.key }, contentType = { _, _ -> 0 }) { i, entry ->
                        val isTarget by remember(i) { derivedStateOf { selected == i } }
                        ListRow(
                            title = entryTitle(entry),
                            detail = entryDetail(entry),
                            onClick = { onOpen(entry) },
                            modifier = Modifier
                                .then(if (isTarget) Modifier.focusRequester(restore) else Modifier)
                                .then(if (i == 0 && upFocus != null) Modifier.focusProperties { up = upFocus } else Modifier)
                                .onFocusChanged {
                                    if (it.isFocused) {
                                        selected = i
                                        onFocused(entry)
                                    }
                                },
                        )
                    }
                }
            }
            Spacer(Modifier.width(60.dp))
            Column(Modifier.width(32.dp).fillMaxHeight()) {
                Spacer(Modifier.height(PANE_HEADER_HEIGHT + 8.dp))
                AlphaIndexBar(
                    index = index,
                    currentPos = { IndexNav.positionFor(index, selected) },
                    onLetterFocused = { letter ->
                        // Jump only when the letter changes: on entering the index the row stays the same.
                        if (IndexNav.letterFor(index, selected) != letter.letter) {
                            selected = letter.firstIndex
                            scope.launch { state.scrollToItem(letter.firstIndex) }
                            entries.getOrNull(letter.firstIndex)?.let(onFocused)
                        }
                    },
                    onLetterClick = {
                        scope.launch {
                            withFrameNanos { }
                            runCatching { restore.requestFocus(FocusDirection.Enter) }
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ListRow(title: String, detail: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(ROW_HEIGHT),
        shape = ClickableSurfaceDefaults.shape(shape = CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Light,
            focusedContainerColor = Light.copy(alpha = 0.12f),
            focusedContentColor = Light,
            pressedContainerColor = Light.copy(alpha = 0.2f),
            pressedContentColor = Light,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        glow = ClickableSurfaceDefaults.glow(),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (detail.isNotEmpty()) {
                Spacer(Modifier.width(16.dp))
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Soft backdrop of the selected item, updated after 250 ms of steady focus. */
@Composable
internal fun SelectionBackdrop(selected: () -> GridEntry?) {
    val current by rememberUpdatedState(selected)
    var url by remember { mutableStateOf(selected()?.let(::backdropOf)) }
    LaunchedEffect(Unit) {
        snapshotFlow { current()?.let(::backdropOf) }.collectLatest {
            delay(BACKDROP_DELAY_MS)
            url = it
        }
    }
    SoftBackdrop(url = url, modifier = Modifier.fillMaxSize())
}

@Immutable
private class ShownPoster(val entry: GridEntry, val url: String?, val bitmap: ImageBitmap?)

/**
 * Large poster (`w500` decoded at 560x840 px) of the selected item: changes after 120 ms
 * of steady focus, only once the image is ready, with a 200 ms crossfade. Without a poster: the title.
 */
@Composable
private fun LargePoster(selected: () -> GridEntry?, isFavorite: (GridEntry) -> Boolean, modifier: Modifier = Modifier) {
    val context = LocalPlatformContext.current
    val density = LocalDensity.current
    val wPx = with(density) { POSTER_WIDTH.roundToPx() }
    val hPx = with(density) { POSTER_HEIGHT.roundToPx() }
    val current by rememberUpdatedState(selected)
    var shown by remember { mutableStateOf<ShownPoster?>(null) }

    LaunchedEffect(wPx, hPx) {
        snapshotFlow { current() }.collectLatest { entry ->
            if (entry == null) {
                shown = null
                return@collectLatest
            }
            if (shown != null) delay(POSTER_DELAY_MS)
            val url = largePosterOf(entry)
            if (url != null && shown?.url == url) return@collectLatest
            val bitmap = url?.let {
                val request = ImageRequest.Builder(context).data(it).size(wPx, hPx).build()
                val result = SingletonImageLoader.get(context).execute(request)
                (result as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
            }
            shown = ShownPoster(entry, url, bitmap)
        }
    }

    val shape = RoundedCornerShape(16.dp)
    Box(modifier.clip(shape).background(Raised, shape)) {
        Crossfade(targetState = shown, animationSpec = tween(POSTER_FADE_MS), label = "poster") { s ->
            if (s != null) {
                Box(Modifier.fillMaxSize()) {
                    if (s.bitmap != null) {
                        Image(
                            bitmap = s.bitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                            Text(
                                entryTitle(s.entry),
                                style = MaterialTheme.typography.headlineMedium,
                                color = Light,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    // Keyed on the shown entry (not on `selected`), so it fades together with the poster.
                    if (isFavorite(s.entry)) {
                        CornerIconChip(
                            icon = R.drawable.ic_bookmark_fill,
                            iconSize = 14.dp,
                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                        )
                    }
                }
            }
        }
    }
}
