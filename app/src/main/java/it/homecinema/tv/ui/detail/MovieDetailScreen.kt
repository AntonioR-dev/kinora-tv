package it.homecinema.tv.ui.detail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.Formats
import it.homecinema.tv.ui.catalog.MovieDetailModel
import it.homecinema.tv.ui.components.BackdropLayer
import it.homecinema.tv.ui.components.FocusLabelHost
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MetaLine
import it.homecinema.tv.ui.components.RoundIconButton
import it.homecinema.tv.ui.components.ScrimStyle
import it.homecinema.tv.ui.components.TitleLogo
import it.homecinema.tv.ui.theme.ActionHeight
import it.homecinema.tv.ui.theme.ChromeHeight
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Raised

/** Duration of the transition between page A and page B (`graphicsLayer` only). */
internal const val PAGE_ANIM_MS = 250

/** Upward shift of page B. */
internal val PAGE_SHIFT = 300.dp

private enum class MoviePanel { NONE, MORE, VERSIONS }

/**
 * Movie detail screen (docs/METADATA_PLAN.md §1.4). Page A: logo, data row, overview, technical row, actions;
 * page B (with focus in the cast): everything moves up by 300 dp, the logo stays, the rest fades out,
 * and the cast is shown.
 * Focus: enters on Play; up from the actions = "..."; down = cast; up from the cast = Play.
 * Back: closes the panels (handled by `SidePanel`), otherwise FilmApp handles it.
 * [model] null -> "Content no longer available".
 */
@Composable
internal fun MovieDetailScreen(
    model: MovieDetailModel?,
    refresh: MetadataRefreshUi,
    onRefreshMetadata: () -> Unit,
    onOptionsClosed: () -> Unit,
    fix: FixMetadataUi,
    /** Confirmed: hide this title and leave the page. */
    onHide: () -> Unit,
    /** The page took the place of one merged by a change asked there: it starts on "...". */
    startOnOptions: Boolean,
    onStartedOnOptions: () -> Unit,
    onPlay: (file: FileRef, startMs: Long) -> Unit,
    onRestart: (file: FileRef) -> Unit,
    onToggleFavorite: () -> Unit,
    onSetWatched: (Boolean) -> Unit,
    onClearProgress: () -> Unit,
) {
    val fmt = rememberFormatStrings()
    if (model == null) {
        UnavailableContent()
        return
    }
    val item = model.item
    val mainFile = DetailLogic.mainFile(model.files)
    val playFocus = remember { FocusRequester() }
    val moreFocus = remember { FocusRequester() }
    val castFocus = remember { FocusRequester() }
    val versionsFocus = remember { FocusRequester() }
    var panel by remember { mutableStateOf(MoviePanel.NONE) }
    var castFocused by remember { mutableStateOf(false) }
    var fixing by remember { mutableStateOf(false) }
    var hiding by remember { mutableStateOf(false) }
    val onOptions = remember { startOnOptions }
    val page by animateFloatAsState(
        targetValue = if (castFocused) 1f else 0f,
        animationSpec = tween(PAGE_ANIM_MS),
        label = "moviePage",
    )
    val hasCast = model.cast.isNotEmpty()

    InitialFocus(if (onOptions) moreFocus else playFocus)
    LaunchedEffect(Unit) { if (onOptions) onStartedOnOptions() }

    fun closePanel(back: FocusRequester) {
        // The outcome of a refresh has been read.
        if (panel == MoviePanel.MORE) onOptionsClosed()
        panel = MoviePanel.NONE
        runCatching { back.requestFocus() }
    }

    FocusLabelHost(Modifier.fillMaxSize().background(Dark)) {
        BackdropLayer(url = item.backdropUrl, scrim = ScrimStyle.Detail)
        if (item.backdropUrl == null) NoBackdropGradient()

        // Pages A and B move together; the logo stays fixed on top.
        Column(
            Modifier
                .fillMaxWidth()
                .wrapContentHeight(align = Alignment.Top, unbounded = true)
                .padding(top = 200.dp)
                .graphicsLayer { translationY = -PAGE_SHIFT.toPx() * page },
        ) {
            Column(Modifier.graphicsLayer { alpha = 1f - page }) {
                MetaLine(
                    parts = DetailLogic.movieMetaParts(item, fmt),
                    badge = model.certification,
                    rating = model.rating?.takeIf { it > 0 }?.let(Formats::rating),
                    modifier = Modifier.padding(start = SAFE_H),
                )
                Spacer(Modifier.height(16.dp))
                Box(Modifier.padding(start = SAFE_H).width(560.dp).height(OVERVIEW_4_LINES)) {
                    if (!model.overview.isNullOrBlank()) {
                        Text(
                            model.overview,
                            style = MaterialTheme.typography.bodyLarge,
                            color = Light,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.height(20.dp).padding(start = SAFE_H), contentAlignment = Alignment.CenterStart) {
                    TechRow(model.tech, model.files.size)
                }
                Spacer(Modifier.height(28.dp))
                MovieActionRow(
                    progress = model.progress,
                    fileCount = model.files.size,
                    isFavorite = model.isFavorite,
                    isWatched = model.isWatched,
                    playFocus = playFocus,
                    versionsFocus = versionsFocus,
                    upFocus = moreFocus,
                    downFocus = if (hasCast) castFocus else null,
                    onPlay = {
                        if (mainFile != null) onPlay(mainFile, DetailLogic.resumeMs(model.progress))
                    },
                    onRestart = { if (mainFile != null) onRestart(mainFile) },
                    onToggleFavorite = onToggleFavorite,
                    onToggleWatched = { onSetWatched(!model.isWatched) },
                    onVersions = { panel = MoviePanel.VERSIONS },
                    modifier = Modifier.padding(start = SAFE_H),
                )
            }
            if (hasCast) {
                // The "Cast" heading peeks out at the bottom of page A.
                // 56 dp + the 8 dp the buttons lost (48 -> ActionHeight 40): the cast keeps the same y.
                Spacer(Modifier.height(56.dp + (48.dp - ActionHeight)))
                CastSection(
                    cast = model.cast,
                    rowFocus = castFocus,
                    upFocus = playFocus,
                    onFocusInside = { castFocused = it },
                )
            }
        }

        TitleLogo(
            logoUrl = item.logoUrl,
            title = item.title,
            maxWidth = 420.dp,
            maxHeight = 140.dp,
            modifier = Modifier.padding(start = SAFE_H, top = 40.dp),
        )
        RoundIconButton(
            icon = R.drawable.ic_more_horiz,
            contentDescription = stringResource(R.string.detail_more),
            onClick = {
                fixing = false
                panel = MoviePanel.MORE
            },
            size = ChromeHeight,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 27.dp, end = SAFE_H)
                .focusRequester(moreFocus)
                .focusProperties { down = playFocus },
        )

        MovieMorePanel(
            visible = panel == MoviePanel.MORE,
            files = model.files,
            isWatched = model.isWatched,
            hasProgress = model.progress != null,
            fixing = fixing,
            onFixing = { fixing = it },
            fix = fix,
            onFixed = { closePanel(moreFocus) },
            refresh = refresh,
            onRefresh = onRefreshMetadata,
            onHide = { hiding = true },
            onDismiss = { closePanel(moreFocus) },
            onMarkUnwatched = {
                onSetWatched(false)
                closePanel(moreFocus)
            },
            onClearProgress = {
                onClearProgress()
                closePanel(moreFocus)
            },
        )
        if (hiding) {
            HideDialog(
                title = item.title,
                onConfirm = {
                    hiding = false
                    // Leaving this way does not close the panel.
                    onOptionsClosed()
                    onHide()
                },
                onCancel = { hiding = false },
            )
        }
        VersionsPanel(
            visible = panel == MoviePanel.VERSIONS,
            files = model.files,
            onDismiss = { closePanel(versionsFocus) },
            onPick = { file ->
                panel = MoviePanel.NONE
                onPlay(file, DetailLogic.resumeMs(model.progress))
            },
        )
    }
}

/** Height of a 4-line overview: 4 x 22 sp (`bodyLarge` line height) = 88 dp; update if that line height changes. */
private val OVERVIEW_4_LINES = 88.dp

/** Background without an image: dark gradient. */
@Composable
internal fun NoBackdropGradient() {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Raised, Dark))),
    )
}

/** Item no longer in the library: message; FilmApp handles Back. */
@Composable
internal fun UnavailableContent() {
    Box(Modifier.fillMaxSize().background(Dark), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.detail_unavailable),
                style = MaterialTheme.typography.headlineMedium,
                color = Light,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.detail_unavailable_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
