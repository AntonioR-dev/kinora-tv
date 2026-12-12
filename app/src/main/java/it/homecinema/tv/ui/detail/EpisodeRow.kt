package it.homecinema.tv.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.SeasonUi
import it.homecinema.tv.ui.components.WideCard
import it.homecinema.tv.ui.theme.Light

private val EPISODE_WIDTH = 208.dp

/**
 * Row of a season's episodes: 16:9 tiles 208x117 (`w300` still; without a still, the show's backdrop
 * [fallbackImageUrl] darkened, with "E5"), below it "S01 E05", the title and " · Watched".
 * - [targetIndex]/[targetFocus]: starting episode (or first) for entering the row and for down from the tabs.
 * - [rowFocus]: enters the row at the last episode visited (fallback [targetFocus]).
 * - up = [upFocus] (season tab), down = [downFocus] (page B).
 * - [onFocusEpisode]: the episode with focus, null when focus leaves the row.
 * - OK = [onClick]; MENU key or long press = [onMenu].
 * The scroll [state] must be created per season with `initialFirstVisibleItemIndex = targetIndex`
 * so the starting episode is already composed when it receives focus.
 */
@Composable
internal fun EpisodeRow(
    season: SeasonUi,
    state: LazyListState,
    fallbackImageUrl: String?,
    targetIndex: Int,
    targetFocus: FocusRequester,
    rowFocus: FocusRequester,
    upFocus: FocusRequester,
    downFocus: FocusRequester,
    onFocusEpisode: (EpisodeUi?) -> Unit,
    onClick: (EpisodeUi) -> Unit,
    onMenu: (EpisodeUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fmt = rememberFormatStrings()
    LazyRow(
        state = state,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { if (!it.hasFocus) onFocusEpisode(null) }
            .focusRequester(rowFocus)
            .focusRestorer(targetFocus),
        contentPadding = PaddingValues(horizontal = SAFE_H, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        itemsIndexed(season.episodes, key = { _, ep -> ep.ref.mediaKey }) { index, ep ->
            Column(Modifier.width(EPISODE_WIDTH)) {
                WideCard(
                    imageUrl = ep.stillUrl ?: fallbackImageUrl,
                    fallbackText = DetailLogic.episodeFallbackText(ep, fmt),
                    onClick = { onClick(ep) },
                    modifier = Modifier
                        .then(if (index == targetIndex) Modifier.focusRequester(targetFocus) else Modifier)
                        .focusProperties {
                            up = upFocus
                            down = downFocus
                        }
                        .onPreviewKeyEvent { event ->
                            if (event.key == Key.Menu) {
                                if (event.type == KeyEventType.KeyUp) onMenu(ep)
                                true
                            } else {
                                false
                            }
                        },
                    fraction = ep.fraction,
                    watched = ep.watched,
                    onLongClick = { onMenu(ep) },
                    onFocused = { onFocusEpisode(ep) },
                    dimImage = ep.stillUrl == null,
                )
                Spacer(Modifier.height(8.dp))
                Text(ep.code, style = MaterialTheme.typography.labelLarge, color = Light, maxLines = 1)
                val line = DetailLogic.episodeSubtitle(ep, stringResource(R.string.detail_watched))
                if (line != null) {
                    Text(
                        line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
