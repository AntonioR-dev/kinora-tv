@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.library

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.WideArt
import it.homecinema.tv.ui.components.WideArtCard

private val CELL_PADDING = 9.dp

/**
 * Tiles view (docs/UI_DESIGN.md §A.3): a single list of equal 16:9 tiles, [WideLayouts.COLUMNS] per row,
 * in alphabetical order (backdrop with logo, cropped poster, or just the title, see [WideArt]).
 * The space between cells comes from the 9 dp horizontal margin of each one; rows are 24 dp apart.
 *
 * Focus (like [LibraryGrid]):
 * - Entering from above with the view at the top: down from the tab to the first cell; down from the toggle
 *   ([isToggleFocused]) to the last cell of the first row.
 * - Up from the first row: to the tab ([upFocus]); from the last cell of the first row to the toggle
 *   ([toggleFocus]), if the row has more than one cell.
 * - [restore] is attached to cell number [restoreIndex] (-1 = none), an index into [layout].
 */
@Composable
fun WideGrid(
    layout: WideLayout,
    state: LazyGridState,
    onOpen: (GridEntry) -> Unit,
    onFocused: (GridEntry) -> Unit,
    modifier: Modifier = Modifier,
    upFocus: FocusRequester? = null,
    toggleFocus: FocusRequester? = null,
    isToggleFocused: () -> Boolean = { false },
    restore: FocusRequester? = null,
    restoreIndex: Int = -1,
    isFavorite: (GridEntry) -> Boolean = { false },
) {
    val firstCell = remember { FocusRequester() }
    val lastFirstRowCell = remember { FocusRequester() }
    val firstRowCount = layout.firstRowCount

    Box(
        modifier
            .focusProperties {
                onEnter = {
                    // Only for remote-control moves: the code's own requestFocus calls (Enter) pass through.
                    if (requestedFocusDirection == FocusDirection.Down && state.firstVisibleItemIndex == 0) {
                        val target = if (isToggleFocused()) lastFirstRowCell else firstCell
                        runCatching { target.requestFocus(FocusDirection.Enter) }
                    }
                }
            }
            .focusGroup(),
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(WideLayouts.COLUMNS),
            state = state,
            // 39 + 9 dp of cell margin = 48 dp safe margin; the vertical padding leaves room for the 1.08 scale.
            contentPadding = PaddingValues(horizontal = 39.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            itemsIndexed(
                layout.cells,
                key = { _, c -> c.key },
                // A single type: if a tile's art changes, the cell (and its focus) stays the same.
                contentType = { _, _ -> 0 },
            ) { index, cell ->
                val focus = cellFocusModifier(
                    index = index,
                    firstRowCount = firstRowCount,
                    upFocus = upFocus,
                    toggleFocus = toggleFocus,
                    firstCell = firstCell,
                    lastFirstRowCell = lastFirstRowCell,
                    restore = restore?.takeIf { index == restoreIndex },
                )
                Box(Modifier.padding(horizontal = CELL_PADDING), contentAlignment = Alignment.Center) {
                    val entry = cell.entry
                    WideArtCard(
                        title = entryTitle(entry),
                        art = cell.art,
                        onClick = { onOpen(entry) },
                        onFocused = { onFocused(entry) },
                        badgeCount = (entry as? GridEntry.Collection)?.members?.size,
                        favorite = isFavorite(entry),
                        modifier = focus,
                    )
                }
            }
        }
    }
}

private fun cellFocusModifier(
    index: Int,
    firstRowCount: Int,
    upFocus: FocusRequester?,
    toggleFocus: FocusRequester?,
    firstCell: FocusRequester,
    lastFirstRowCell: FocusRequester,
    restore: FocusRequester?,
): Modifier {
    var m: Modifier = Modifier
    val lastOfFirstRow = index == firstRowCount - 1
    if (index < firstRowCount) {
        // With a single cell in the first row, "up" stays on the tab, which would otherwise be unreachable.
        val up = if (toggleFocus != null && lastOfFirstRow && firstRowCount > 1) toggleFocus else upFocus
        if (up != null) m = m.focusProperties { this.up = up }
    }
    if (index == 0) m = m.focusRequester(firstCell)
    if (lastOfFirstRow) m = m.focusRequester(lastFirstRowCell)
    if (restore != null) m = m.focusRequester(restore)
    return m
}
