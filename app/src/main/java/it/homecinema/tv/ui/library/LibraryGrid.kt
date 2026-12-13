@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.library

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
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
import it.homecinema.tv.ui.components.PosterCard

/** Columns of the catalog grid (docs/METADATA_PLAN.md §1.2). */
internal const val GRID_COLUMNS = 7
private val CARD_WIDTH = 106.dp
private val CARD_HEIGHT = 159.dp
private const val TYPE_SINGLE = 0
private const val TYPE_COLLECTION = 1

/**
 * 7-column grid without titles (docs/METADATA_PLAN.md §1.2): 106x159 dp cards, 20/24 dp spacing, 48 dp side margins.
 * Collections show the badge with the number of movies.
 *
 * Focus:
 * - [upFocus]: "up" destination from the first row (the tab); [toggleFocus]: "up" from the last 2 columns
 *   of the first row (the toggle). Null = default behaviour.
 * - Entering from above (down from the tab) focus goes to the first card; if [isToggleFocused] is true
 *   (down from the toggle) to the last card of the first row. Only works with the grid at the top;
 *   otherwise the geometric search applies.
 * - [restore] is attached to card number [restoreIndex] (-1 = none): used to restore focus.
 *
 * [onFocused] is called when a card takes focus; [onOpen] on OK.
 */
@Composable
fun LibraryGrid(
    entries: List<GridEntry>,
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
    val firstCard = remember { FocusRequester() }
    val lastColumnCard = remember { FocusRequester() }
    val lastColumnIndex = minOf(GRID_COLUMNS, entries.size) - 1

    Box(
        modifier
            .focusProperties {
                onEnter = {
                    // Only for remote-control moves: the code's own requestFocus calls (Enter) pass through.
                    if (requestedFocusDirection == FocusDirection.Down && state.firstVisibleItemIndex == 0) {
                        val target = if (isToggleFocused()) lastColumnCard else firstCard
                        runCatching { target.requestFocus(FocusDirection.Enter) }
                    }
                }
            }
            .focusGroup(),
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(GRID_COLUMNS),
            state = state,
            // The vertical padding leaves room for the card's 1.08 scale-up.
            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            itemsIndexed(
                entries,
                key = { _, e -> e.key },
                contentType = { _, e -> if (e is GridEntry.Collection) TYPE_COLLECTION else TYPE_SINGLE },
            ) { index, entry ->
                Box(contentAlignment = Alignment.Center) {
                    PosterCard(
                        title = entryTitle(entry),
                        imageUrl = gridPosterOf(entry),
                        width = CARD_WIDTH,
                        height = CARD_HEIGHT,
                        badgeCount = (entry as? GridEntry.Collection)?.members?.size,
                        favorite = isFavorite(entry),
                        onClick = { onOpen(entry) },
                        onFocused = { onFocused(entry) },
                        modifier = cardFocusModifier(
                            index = index,
                            lastColumnIndex = lastColumnIndex,
                            upFocus = upFocus,
                            toggleFocus = toggleFocus,
                            firstCard = firstCard,
                            lastColumnCard = lastColumnCard,
                            restore = restore?.takeIf { index == restoreIndex },
                        ),
                    )
                }
            }
        }
    }
}

private fun cardFocusModifier(
    index: Int,
    lastColumnIndex: Int,
    upFocus: FocusRequester?,
    toggleFocus: FocusRequester?,
    firstCard: FocusRequester,
    lastColumnCard: FocusRequester,
    restore: FocusRequester?,
): Modifier {
    var m: Modifier = Modifier
    if (index < GRID_COLUMNS) {
        val up = if (toggleFocus != null && index >= GRID_COLUMNS - 2) toggleFocus else upFocus
        if (up != null) m = m.focusProperties { this.up = up }
    }
    if (index == 0) m = m.focusRequester(firstCard)
    if (index == lastColumnIndex) m = m.focusRequester(lastColumnCard)
    if (restore != null) m = m.focusRequester(restore)
    return m
}
