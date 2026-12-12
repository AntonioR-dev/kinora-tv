package it.homecinema.tv.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.CastUi
import it.homecinema.tv.ui.components.CastCircle
import it.homecinema.tv.ui.theme.Light

/**
 * "Cast" heading and a row of circles (at most 15). [rowFocus] moves focus into the row (to the last
 * circle visited, otherwise the first); up from any circle = [upFocus]. [onFocusInside] tells whether
 * focus is inside the row (the detail screen uses it to switch to page B). OK on the circles does nothing.
 */
@Composable
internal fun CastSection(
    cast: List<CastUi>,
    rowFocus: FocusRequester,
    upFocus: FocusRequester,
    onFocusInside: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shown = cast.take(DetailLogic.CAST_MAX)
    if (shown.isEmpty()) return
    val first = remember { FocusRequester() }
    Column(modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.detail_cast),
            style = MaterialTheme.typography.titleLarge,
            color = Light,
            modifier = Modifier.padding(start = SAFE_H),
        )
        Spacer(Modifier.height(12.dp))
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onFocusInside(it.hasFocus) }
                .focusRequester(rowFocus)
                .focusRestorer(first),
            contentPadding = PaddingValues(horizontal = SAFE_H, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            itemsIndexed(shown, key = { index, _ -> index }) { index, person ->
                CastCircle(
                    name = person.name,
                    character = person.character,
                    photoUrl = person.photoUrl,
                    modifier = Modifier
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                        .focusProperties { up = upFocus },
                )
            }
        }
    }
}

/** Horizontal safe margin (docs/METADATA_PLAN.md §1). */
internal val SAFE_H = 48.dp
