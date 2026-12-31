@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.theme.Light

/**
 * Sub-grid of a collection: the member movies in year order, 7 columns as in docs/METADATA_PLAN.md §1.2.
 * Header: the collection name (or "<first movie> Collection"), the number of movies, and the title and
 * year of the selected one; soft backdrop of the selected movie. On opening, focus goes to the first
 * movie; on returning from the detail screen, to the movie that opened it (state saved with `SaveableStateProvider`).
 * Back is handled by whoever holds the screen stack.
 */
@Composable
fun CollectionGridScreen(
    entry: GridEntry.Collection,
    onOpen: (CatalogItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val members = remember(entry) { entry.members.map { GridEntry.Single(it) } }
    val keyIndex = remember(members) { indexByKey(members) }
    val gridState = rememberLazyGridState()
    val restore = remember { FocusRequester() }
    val focusedKey = rememberSaveable { mutableStateOf<String?>(null) }
    var restoreKey by rememberSaveable { mutableStateOf<String?>(null) }
    var restorePending by rememberSaveable { mutableStateOf(true) }
    var restoreAt by rememberSaveable { mutableIntStateOf(0) }
    val restoreIndex = restoreIndexOf(restoreKey, true, keyIndex, restoreAt)
    val selected: () -> GridEntry? = { focusedKey.value?.let { k -> keyIndex[k]?.let(members::getOrNull) } }

    LaunchedEffect(restorePending) {
        if (restorePending && members.isNotEmpty()) gridState.revealItem(restoreIndex)
    }
    InitialFocus(restore, enabled = restorePending)

    Box(modifier.fillMaxSize()) {
        SelectionBackdrop(selected)
        Column(Modifier.fillMaxSize().padding(top = 27.dp)) {
            Text(
                collectionName(entry),
                style = MaterialTheme.typography.headlineMedium,
                color = Light,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 48.dp),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .padding(horizontal = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    pluralStringResource(R.plurals.catalog_movies, members.size, members.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = Light,
                    maxLines = 1,
                )
                SelectedLabel(selected)
            }
            LibraryGrid(
                entries = members,
                state = gridState,
                onOpen = { e ->
                    restoreKey = e.key
                    restoreAt = keyIndex[e.key] ?: 0
                    restorePending = true
                    (e as? GridEntry.Single)?.let { onOpen(it.item) }
                },
                onFocused = { e ->
                    focusedKey.value = e.key
                    restorePending = false
                },
                restore = restore,
                restoreIndex = restoreIndex,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}
