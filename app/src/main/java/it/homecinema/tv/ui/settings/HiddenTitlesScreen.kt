package it.homecinema.tv.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.HiddenRow
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.user.model.UserMediaType

/** The row to focus once the one at [removed] is gone from a list now [size] long; null when it is empty. */
internal fun focusAfterRestore(removed: Int, size: Int): Int? =
    if (size <= 0) null else removed.coerceIn(0, size - 1)

/** Settings > Library > Hidden titles: OK shows a title again. */
@Composable
internal fun HiddenTitlesScreen(rows: List<HiddenRow>, onShow: (HiddenRow) -> Unit) {
    var target by rememberSaveable { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val at = focusAfterRestore(target, rows.size)

    ScreenScaffold(stringResource(R.string.hidden_titles)) {
        Text(
            stringResource(if (rows.isEmpty()) R.string.hidden_intro_empty else R.string.hidden_intro),
            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = Light.copy(alpha = 0.8f),
        )
        if (rows.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.hidden_empty),
                    style = MaterialTheme.typography.titleMedium,
                    color = Light.copy(alpha = 0.6f),
                )
            }
        } else {
            // Room for the focused row, which grows, at the ends of the list.
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 4.dp)) {
                itemsIndexed(rows, key = { _, row -> row.keys.min() }) { i, row ->
                    val type = stringResource(
                        if (row.type == UserMediaType.MOVIE) R.string.hidden_type_movie else R.string.hidden_type_show,
                    )
                    MenuRow(
                        row.title,
                        { onShow(row) },
                        Modifier
                            .onFocusChanged { if (it.isFocused) target = i }
                            .then(if (i == at) Modifier.focusRequester(focus) else Modifier),
                        supporting = listOfNotNull(row.year?.toString(), type).joinToString(" · "),
                        value = if (row.inLibrary) null else stringResource(R.string.hidden_not_here),
                    )
                }
            }
        }
    }
    // On entry, and again each time a row is gone.
    InitialFocus(focus, key = rows.size, enabled = rows.isNotEmpty())
}
