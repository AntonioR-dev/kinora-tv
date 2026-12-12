@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.SeasonUi
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.SelectedFaint

private const val TAB_FOCUSED_SCALE = 1.05f

/** "Season N" or "Specials" (season 0). */
@Composable
internal fun seasonLabel(number: Int): String =
    if (number == 0) stringResource(R.string.detail_specials) else stringResource(R.string.detail_season, number)

/**
 * Pill-shaped season tabs (h 36, inner padding 16, spacing 8): selected is [SelectedFaint], focused
 * is [Light] with [Dark] text. The season changes on focus ([onSelect]). When re-entering the row,
 * focus goes to the selected tab ([selectedFocus]); up = [upFocus] ("..."), down = [downFocus]
 * (starting episode or first of the season). Scrollable row: 8 seasons + Specials do not
 * fit in 864 dp.
 */
@Composable
internal fun SeasonTabs(
    seasons: List<SeasonUi>,
    selected: Int,
    onSelect: (Int) -> Unit,
    selectedFocus: FocusRequester,
    upFocus: FocusRequester,
    downFocus: FocusRequester,
    onFocusInside: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Starts with the selected tab already composed (with one context tab on the left): it is the
    // destination of "up" from the episodes and of "down" from "...".
    val selectedIndex = seasons.indexOfFirst { it.number == selected }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 1).coerceAtLeast(0))
    LaunchedEffect(selectedIndex) {
        val visible = state.layoutInfo.visibleItemsInfo
        if (visible.isNotEmpty() && visible.none { it.index == selectedIndex }) {
            state.scrollToItem((selectedIndex - 1).coerceAtLeast(0))
        }
    }
    LazyRow(
        state = state,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { onFocusInside(it.hasFocus) }
            .focusRestorer(selectedFocus),
        contentPadding = PaddingValues(horizontal = SAFE_H, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(seasons, key = { it.number }) { season ->
            val isSelected = season.number == selected
            Surface(
                onClick = { onSelect(season.number) },
                modifier = Modifier
                    .height(36.dp)
                    .then(if (isSelected) Modifier.focusRequester(selectedFocus) else Modifier)
                    .onFocusChanged { if (it.isFocused) onSelect(season.number) }
                    .focusProperties {
                        up = upFocus
                        down = downFocus
                    },
                shape = ClickableSurfaceDefaults.shape(shape = CircleShape),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (isSelected) SelectedFaint else Color.Transparent,
                    contentColor = if (isSelected) Light else Light.copy(alpha = 0.75f),
                    focusedContainerColor = Light,
                    focusedContentColor = Dark,
                    pressedContainerColor = Light,
                    pressedContentColor = Dark,
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = TAB_FOCUSED_SCALE),
                glow = ClickableSurfaceDefaults.glow(),
            ) {
                Box(Modifier.padding(horizontal = 16.dp).height(36.dp), contentAlignment = Alignment.Center) {
                    Text(seasonLabel(season.number), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }
}
