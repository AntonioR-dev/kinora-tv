package it.homecinema.tv.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.FormatStrings
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.components.FOCUSED_CARD_SCALE
import it.homecinema.tv.ui.components.ProgressBar
import it.homecinema.tv.ui.components.tileBarFraction
import it.homecinema.tv.ui.detail.DetailLogic
import it.homecinema.tv.ui.detail.seasonLabel
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Raised
import it.homecinema.tv.ui.theme.Scrim
import it.homecinema.tv.ui.theme.SelectedFaint
import java.util.Locale

private const val PANEL_FADE_MS = 220

/** Height of the panel, anchored to the bottom of the screen (y 304–540). */
private val PANEL_HEIGHT = 236.dp

/** How far the controls block (title, buttons, bar, tabs) moves up with the panel open. */
internal val PANEL_SHIFT = 230.dp

/** Bottom of the tab row: the pill is 26 dp tall, its top at y 500 (bottom at y 526). */
internal val TABS_BOTTOM = 14.dp

private val TAB_HEIGHT = 26.dp

/** Width of the plot column; the technical-data column takes the rest (x 600–912). */
private val INFO_TEXT_WIDTH = 520.dp

/** Episode tile: same as the one on the series detail screen (208x117 dp, image at 416x234 px). */
private val CARD_WIDTH = 208.dp
private val CARD_HEIGHT = 117.dp

/** The tab that has focus (or contains the focused element); null with the panel closed. */
private fun currentTab(focus: PlayerFocus): PlayerTab? = when (focus) {
    is PlayerFocus.Tab -> focus.tab
    is PlayerFocus.Season, is PlayerFocus.Episode -> PlayerTab.EPISODES
    else -> null
}

/**
 * Pill of a tab or of a season, as in the rest of the app: focused is [Light] with [Dark] text;
 * selected without focus is [SelectedFaint] with [Light] text; otherwise just text at 60%.
 */
@Composable
private fun PanelPill(label: String, focused: Boolean, selected: Boolean) {
    val fill by animateColorAsState(
        when {
            focused -> Light
            selected -> SelectedFaint
            else -> Color.Transparent
        },
        tween(150),
        label = "panelPillFill",
    )
    val textColor = when {
        focused -> Dark
        selected -> Light
        else -> Light.copy(alpha = 0.6f)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.height(TAB_HEIGHT).background(fill, CircleShape).padding(horizontal = 12.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            color = textColor,
            maxLines = 1,
        )
    }
}

/**
 * Tabs under the times, visible with the controls (empty if there are none: file opened from the Browser). With the
 * panel open the current tab stays highlighted even if the focus is lower down.
 */
@Composable
internal fun PlayerTabRow(ui: PlayerUiState, modifier: Modifier = Modifier) {
    val tabs = ui.tabs
    if (tabs.isEmpty()) return
    val focus = ui.focus
    val current = currentTab(focus)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tabs.forEach { tab ->
            val label = stringResource(if (tab == PlayerTab.INFO) R.string.player_tab_info else R.string.player_tab_episodes)
            PanelPill(label, focused = focus == PlayerFocus.Tab(tab), selected = current == tab)
        }
    }
}

/**
 * Panel below the bar (y 304–540, no glass: only the PlayerOverlay scrim), open when the
 * focus is on a tab, on the seasons or on an episode. Nothing in here is focusable: the
 * focus stays virtual and the tiles are highlighted from the state.
 */
@Composable
internal fun PlayerPanel(ui: PlayerUiState, info: PlaybackInfo, modifier: Modifier = Modifier) {
    val focus = ui.focus
    // During the closing fade the tab that was open is still needed.
    val last = remember { arrayOfNulls<PlayerTab>(1) }
    val open = currentTab(focus)
    if (open != null) last[0] = open
    val slide = with(LocalDensity.current) { 16.dp.roundToPx() }
    AnimatedVisibility(
        visible = open != null,
        enter = fadeIn(tween(PANEL_FADE_MS)) + slideInVertically(tween(PANEL_FADE_MS)) { slide },
        exit = fadeOut(tween(PANEL_FADE_MS)) + slideOutVertically(tween(PANEL_FADE_MS)) { slide },
        modifier = modifier,
    ) {
        Box(Modifier.fillMaxWidth().height(PANEL_HEIGHT)) {
            when (open ?: last[0]) {
                PlayerTab.INFO -> InfoTab(ui, info)
                PlayerTab.EPISODES -> ui.episodes?.let { EpisodesTab(ui, it) }
                null -> Unit
            }
        }
    }
}

/**
 * Info tab: on the left the plot (the title is already in the controls, and for movies the data line: year,
 * runtime, genres); on the right the video, audio and subtitles in use, read from the tracks.
 */
@Composable
private fun InfoTab(ui: PlayerUiState, info: PlaybackInfo) {
    val audio = menuItems(PlayerButton.AUDIO, ui).firstOrNull { it.checked }?.label
    val subtitles = menuItems(PlayerButton.SUBTITLES, ui).firstOrNull { it.checked }?.label
    val rows = listOf(
        stringResource(R.string.player_info_video) to PlayerInfoText.video(ui.tracks),
        stringResource(R.string.player_menu_audio) to audio,
        stringResource(R.string.player_menu_subtitles) to subtitles,
    ).filter { it.second != null }
    Row(Modifier.fillMaxWidth().padding(start = SIDE_MARGIN, end = SIDE_MARGIN, top = 16.dp)) {
        Column(Modifier.width(INFO_TEXT_WIDTH)) {
            info.facts.joinToString(" · ").ifEmpty { null }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                    color = Light.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
            }
            info.overview?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Light.copy(alpha = 0.85f),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(32.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            rows.forEach { (label, value) -> InfoRow(label, value.orEmpty()) }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column {
        Text(
            label.uppercase(Locale.ROOT),
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
            color = Light.copy(alpha = 0.55f),
            maxLines = 1,
        )
        Text(
            value,
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
            color = Light.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Episodes tab: the seasons on top (only if there is more than one), below them the episodes of the shown season,
 * which is the focused one or, with the focus on the tab, the one of the episode being played.
 */
@Composable
private fun EpisodesTab(ui: PlayerUiState, episodes: PlayerEpisodes) {
    val focus = ui.focus
    val lastSeason = episodes.seasons.lastIndex
    val shownSeason = when (focus) {
        is PlayerFocus.Season -> focus.season
        is PlayerFocus.Episode -> focus.season
        else -> episodes.seasonIndex
    }.coerceIn(0, lastSeason)
    val multiSeason = episodes.seasons.size > 1
    Column(Modifier.fillMaxWidth().padding(top = if (multiSeason) 8.dp else 20.dp)) {
        if (multiSeason) {
            SeasonChips(episodes, shownSeason, focus)
            Spacer(Modifier.height(8.dp))
        }
        EpisodeCards(episodes, shownSeason, (focus as? PlayerFocus.Episode)?.takeIf { it.season == shownSeason }?.episode)
    }
}

@Composable
private fun SeasonChips(episodes: PlayerEpisodes, shownSeason: Int, focus: PlayerFocus) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (shownSeason - 1).coerceAtLeast(0))
    LaunchedEffect(shownSeason) {
        val visible = state.layoutInfo.visibleItemsInfo
        if (visible.isNotEmpty() && visible.none { it.index == shownSeason }) {
            state.scrollToItem((shownSeason - 1).coerceAtLeast(0))
        }
    }
    LazyRow(
        state = state,
        userScrollEnabled = false,
        contentPadding = PaddingValues(horizontal = SIDE_MARGIN),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(episodes.seasons) { index, season ->
            PanelPill(
                season.name ?: seasonLabel(season.number),
                focused = focus == PlayerFocus.Season(index),
                selected = index == shownSeason,
            )
        }
    }
}

/** The list starts from the episode being played (with one before it) when its season is shown. */
@Composable
private fun EpisodeCards(episodes: PlayerEpisodes, shownSeason: Int, focusedEpisode: Int?) {
    val season = episodes.seasons[shownSeason]
    val fmt = rememberFormatStrings()
    key(shownSeason) {
        val state = rememberLazyListState(
            initialFirstVisibleItemIndex = if (shownSeason == episodes.seasonIndex) (episodes.episodeIndex - 1).coerceAtLeast(0) else 0,
        )
        LaunchedEffect(focusedEpisode) {
            val index = focusedEpisode ?: return@LaunchedEffect
            val layout = state.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
            val whole = item != null && item.offset >= layout.viewportStartOffset &&
                item.offset + item.size <= layout.viewportEndOffset
            if (!whole) state.animateScrollToItem((index - 1).coerceAtLeast(0))
        }
        LazyRow(
            state = state,
            userScrollEnabled = false,
            contentPadding = PaddingValues(horizontal = SIDE_MARGIN, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(season.episodes) { index, ep ->
                EpisodeCard(
                    ep,
                    episodes.fallbackImageUrl,
                    fmt,
                    focused = index == focusedEpisode,
                    nowPlaying = shownSeason == episodes.seasonIndex && index == episodes.episodeIndex,
                )
            }
        }
    }
}

/**
 * Episode tile with the same images as the series detail screen (the cache is already warm): check mark if
 * watched, progress bar, code and title below; the current episode carries "Now playing".
 */
@Composable
private fun EpisodeCard(ep: EpisodeUi, fallbackImageUrl: String?, fmt: FormatStrings, focused: Boolean, nowPlaying: Boolean) {
    val shape = RoundedCornerShape(10.dp)
    val context = LocalPlatformContext.current
    val density = LocalDensity.current
    val wPx = with(density) { CARD_WIDTH.roundToPx() }
    val hPx = with(density) { CARD_HEIGHT.roundToPx() }
    val imageUrl = ep.stillUrl ?: fallbackImageUrl
    var failed by remember(imageUrl) { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) FOCUSED_CARD_SCALE else 1f, tween(150), label = "episodeScale")
    Column(Modifier.width(CARD_WIDTH)) {
        Box(
            Modifier
                .size(CARD_WIDTH, CARD_HEIGHT)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(shape)
                .background(Raised),
        ) {
            if (imageUrl != null && !failed) {
                val request = remember(imageUrl, wPx, hPx) {
                    ImageRequest.Builder(context).data(imageUrl).size(wPx, hPx).build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onError = { failed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Without a still the image is the series one, dimmed, with the number on top.
            val dim = ep.stillUrl == null
            if (dim && imageUrl != null && !failed) Box(Modifier.fillMaxSize().background(Scrim.copy(alpha = 0.55f)))
            if (imageUrl == null || failed || dim) {
                Text(
                    DetailLogic.episodeFallbackText(ep, fmt),
                    style = MaterialTheme.typography.titleMedium,
                    color = Light,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp),
                )
            }
            if (ep.watched) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).background(Scrim.copy(alpha = 0.6f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painterResource(R.drawable.ic_check_circle_fill),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(Light),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            tileBarFraction(ep.watched, ep.fraction)?.let {
                ProgressBar(it, Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 8.dp))
            }
            when {
                focused -> Box(Modifier.fillMaxSize().border(2.dp, Light, shape))
                nowPlaying -> Box(Modifier.fillMaxSize().border(1.dp, Light.copy(alpha = 0.45f), shape))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(ep.code, style = MaterialTheme.typography.labelLarge, color = Light, maxLines = 1)
        if (nowPlaying) {
            Text(
                stringResource(R.string.player_now_playing),
                style = MaterialTheme.typography.bodySmall,
                color = Light,
                maxLines = 1,
            )
        } else {
            DetailLogic.episodeSubtitle(ep, stringResource(R.string.detail_watched))?.let {
                Text(
                    it,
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
