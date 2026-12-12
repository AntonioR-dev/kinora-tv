@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.library

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import it.homecinema.tv.ui.catalog.IndexEntry
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.SelectedFaint

private val LETTER_HEIGHT = 18.dp
private const val LETTER_FOCUS_SCALE = 1.05f

/** Pure navigation logic for the A–Z index. [index] as produced by `AlphaIndex.build` (entry order). */
internal object IndexNav {
    /** Position in [index] of the letter that contains the entry [itemIndex]; -1 if [index] is empty. */
    fun positionFor(index: List<IndexEntry>, itemIndex: Int): Int {
        if (index.isEmpty()) return -1
        // Last letter with firstIndex <= itemIndex (binary search: firstIndex is ascending).
        var lo = 0
        var hi = index.lastIndex
        var found = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (index[mid].firstIndex <= itemIndex) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    /** Letter of the list entry [itemIndex]; null if [index] is empty. */
    fun letterFor(index: List<IndexEntry>, itemIndex: Int): Char? =
        positionFor(index, itemIndex).takeIf { it >= 0 }?.let { index[it].letter }

    /** First list entry with the letter [letter]; null if the letter is not present. */
    fun targetIndex(index: List<IndexEntry>, letter: Char): Int? =
        index.firstOrNull { it.letter == letter }?.firstIndex
}

/**
 * A–Z index column (docs/METADATA_PLAN.md §1.3): only the letters that are present, 18 dp tall, `labelMedium`.
 * When entering from outside (right from the list, down from the toggle) focus goes to the current letter
 * ([currentPos]). [onLetterFocused] is called when a letter takes focus; OK calls [onLetterClick].
 * Moving left towards the list is handled by the list (`onEnter`).
 */
@Composable
internal fun AlphaIndexBar(
    index: List<IndexEntry>,
    currentPos: () -> Int,
    onLetterFocused: (IndexEntry) -> Unit,
    onLetterClick: (IndexEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberLazyListState()
    val current = remember { FocusRequester() }
    val currentIndex by remember { derivedStateOf { currentPos() } }

    // The current letter stays visible, so that moving in from the right finds it already composed.
    LaunchedEffect(state) {
        snapshotFlow { currentPos() }.collect { pos ->
            if (pos < 0) return@collect
            val info = state.layoutInfo
            val shown = info.visibleItemsInfo.any {
                it.index == pos && it.offset >= info.viewportStartOffset &&
                    it.offset + it.size <= info.viewportEndOffset
            }
            if (!shown) state.scrollToItem((pos - 3).coerceAtLeast(0))
        }
    }

    LazyColumn(
        state = state,
        modifier = modifier
            .width(32.dp)
            .focusProperties {
                onEnter = {
                    if (requestedFocusDirection != FocusDirection.Enter) {
                        runCatching { current.requestFocus(FocusDirection.Enter) }
                    }
                }
            }
            .focusGroup(),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(index, key = { _, e -> e.letter }) { i, entry ->
            Letter(
                letter = entry.letter,
                active = i == currentIndex,
                onClick = { onLetterClick(entry) },
                modifier = Modifier
                    .then(if (i == currentIndex) Modifier.focusRequester(current) else Modifier)
                    .onFocusChanged { if (it.isFocused) onLetterFocused(entry) },
            )
        }
    }
}

@Composable
private fun Letter(letter: Char, active: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.width(28.dp).height(LETTER_HEIGHT),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(6.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (active) SelectedFaint else Color.Transparent,
            contentColor = if (active) Light else MaterialTheme.colorScheme.onSurfaceVariant,
            focusedContainerColor = Light,
            focusedContentColor = Dark,
            pressedContainerColor = Light,
            pressedContentColor = Dark,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = LETTER_FOCUS_SCALE),
        glow = ClickableSurfaceDefaults.glow(),
    ) {
        Box(Modifier.fillMaxWidth().height(LETTER_HEIGHT), contentAlignment = Alignment.Center) {
            Text(letter.toString(), style = MaterialTheme.typography.labelMedium)
        }
    }
}
