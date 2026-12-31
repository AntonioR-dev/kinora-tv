@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.detail

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.library.TitleRefresh
import it.homecinema.tv.library.TitleResult
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.parse.TechTags
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.components.ConfirmDialog
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.SidePanel
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light

/** Section title of the panel. */
@Composable
private fun PanelTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        color = Light,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

/** Panel item: when focused, [Light] background and [Dark] text. */
@Composable
internal fun PanelItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    busy: Boolean = false,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        enabled = enabled,
        // tv-material keeps a disabled item focusable, with a focus that can hardly be seen.
        modifier = modifier.focusProperties { canFocus = enabled },
        leadingContent = icon?.let {
            { Icon(painterResource(it), contentDescription = null, modifier = Modifier.size(20.dp)) }
        },
        headlineContent = {
            Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = supporting?.let {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy) {
                        Spinner(12.dp, 1.5.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Light,
            focusedContainerColor = Light,
            focusedContentColor = Dark,
            pressedContainerColor = Light,
            pressedContentColor = Dark,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Light.copy(alpha = 0.45f),
        ),
    )
}

/** "4.2 GB · 4K DV · DD 5.1" for a file (badges inferred from the name). */
private fun fileDetails(file: FileRef): String? {
    val tech = TechTags.fromFileName(DetailLogic.fileName(file.path))
    return (listOfNotNull(DetailLogic.sizeText(file.size)) + DetailLogic.techBadges(tech))
        .joinToString(" · ").ifEmpty { null }
}

/** What the "Refresh metadata" row shows. */
internal data class MetadataRefreshUi(
    /** null = not asked for, or its outcome has been dismissed. */
    val state: TitleRefresh? = null,
    val hasTmdbKey: Boolean = true,
)

/**
 * The frame of the "Options" panel: the heading stays, the rows scroll under it when they do not fit (the focus
 * moves the list). The first row is "Fix metadata", which replaces the content of the panel ([fixing]); Back
 * returns from it to the rows, with the focus on it.
 */
@Composable
private fun OptionsPanel(
    visible: Boolean,
    fixing: Boolean,
    onFixing: (Boolean) -> Unit,
    fix: FixMetadataUi,
    onDismiss: () -> Unit,
    onFixed: () -> Unit,
    rows: LazyListScope.() -> Unit,
) {
    var cameBack by remember { mutableStateOf(false) }
    val fixRow = remember { FocusRequester() }
    // Holds the focus, unseen, while the content that had it is replaced: without it, for some frames nothing in
    // the panel is focused and the keys reach the page behind.
    var parked by remember { mutableStateOf(false) }
    val parking = remember { FocusRequester() }
    val park: () -> Unit = remember {
        {
            parked = true
            runCatching { parking.requestFocus() }
        }
    }
    SidePanel(
        visible = visible,
        fromStart = false,
        onDismiss = {
            if (fixing) {
                park()
                cameBack = true
                onFixing(false)
            } else {
                onDismiss()
            }
        },
        width = if (fixing) 440.dp else 360.dp,
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Box(
                Modifier
                    .size(1.dp)
                    .focusRequester(parking)
                    .onFocusChanged { if (!it.isFocused) parked = false }
                    .focusProperties { canFocus = parked }
                    .focusable(),
            )
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fixing) {
                    FixMetadataContent(
                        ui = fix,
                        park = park,
                        onDone = onFixed,
                        onOpenSettings = {
                            onDismiss()
                            fix.openTmdbSettings()
                        },
                    )
                } else {
                    InitialFocus(fixRow, enabled = visible && cameBack)
                    PanelTitle(stringResource(R.string.detail_options))
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        // Room for the focused row, which grows, at the ends of the list.
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "fix") {
                            PanelItem(
                                text = stringResource(R.string.detail_fix_metadata),
                                supporting = stringResource(
                                    if (fix.locked) R.string.detail_fix_locked else R.string.detail_fix_hint,
                                ),
                                onClick = {
                                    park()
                                    onFixing(true)
                                },
                                enabled = !fix.locked,
                                icon = R.drawable.ic_edit,
                                modifier = Modifier.focusRequester(fixRow),
                            )
                        }
                        rows()
                    }
                }
            }
        }
    }
}

/** OK does nothing while the refresh runs: the row keeps the focus. */
@Composable
private fun RefreshMetadataItem(refresh: MetadataRefreshUi, onRefresh: () -> Unit) {
    val running = refresh.state is TitleRefresh.Running
    val result = (refresh.state as? TitleRefresh.Finished)?.result
    val needsKey = !running && (!refresh.hasTmdbKey || result == TitleResult.NoKey)
    PanelItem(
        text = stringResource(R.string.detail_refresh_metadata),
        supporting = stringResource(
            when {
                needsKey -> R.string.detail_refresh_needs_key
                running -> R.string.detail_refresh_running
                result is TitleResult.Done -> R.string.detail_refresh_done
                result == TitleResult.NotFound -> R.string.detail_refresh_not_found
                result == TitleResult.Unreachable -> R.string.detail_refresh_unreachable
                result == TitleResult.InvalidKey -> R.string.detail_refresh_invalid_key
                else -> R.string.detail_refresh_hint
            },
        ),
        onClick = { if (!running) onRefresh() },
        // Only a missing key in Settings disables the row: a key saved later enables it again.
        enabled = running || refresh.hasTmdbKey,
        icon = R.drawable.ic_refresh,
        busy = running,
    )
}

/** Hidden only for the profile in use: the guest cannot ([locked]). */
@Composable
private fun HideItem(type: MediaType, locked: Boolean, onClick: () -> Unit) {
    PanelItem(
        text = stringResource(if (type == MediaType.MOVIE) R.string.detail_hide_movie else R.string.detail_hide_show),
        supporting = stringResource(if (locked) R.string.detail_fix_locked else R.string.detail_hide_hint),
        onClick = onClick,
        enabled = !locked,
        icon = R.drawable.ic_eye_off,
    )
}

/** "Hide this title?", over the panel; Cancel and Back leave everything as it is. */
@Composable
internal fun HideDialog(title: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.detail_hide_title, title),
        body = stringResource(R.string.detail_hide_body),
        confirm = stringResource(R.string.detail_hide_confirm),
        cancel = stringResource(R.string.cancel),
        onConfirm = onConfirm,
        onCancel = onCancel,
    )
}

/**
 * Movie "Options" panel (on the right): "Fix metadata", "Refresh metadata", "Hide", "Mark as unwatched" (if watched), "Clear progress"
 * (if there is any) and the file information (focusable items, OK does nothing). Back closes it ([onDismiss],
 * handled by `SidePanel`).
 */
@Composable
internal fun MovieMorePanel(
    visible: Boolean,
    files: List<FileRef>,
    isWatched: Boolean,
    hasProgress: Boolean,
    fixing: Boolean,
    onFixing: (Boolean) -> Unit,
    fix: FixMetadataUi,
    onFixed: () -> Unit,
    refresh: MetadataRefreshUi,
    onRefresh: () -> Unit,
    onHide: () -> Unit,
    onDismiss: () -> Unit,
    onMarkUnwatched: () -> Unit,
    onClearProgress: () -> Unit,
) {
    OptionsPanel(visible, fixing, onFixing, fix, onDismiss, onFixed) {
        item(key = "refresh") { RefreshMetadataItem(refresh, onRefresh) }
        item(key = "hide") { HideItem(MediaType.MOVIE, fix.locked, onHide) }
        if (isWatched) {
            item(key = "unwatched") { PanelItem(stringResource(R.string.detail_mark_unwatched), onMarkUnwatched) }
        }
        if (hasProgress) {
            item(key = "progress") { PanelItem(stringResource(R.string.detail_clear_progress), onClearProgress) }
        }
        item(key = "fileTitle") {
            Box(Modifier.padding(top = 8.dp)) { PanelTitle(stringResource(R.string.detail_file_info)) }
        }
        items(files) { file ->
            PanelItem(text = DetailLogic.fileName(file.path), supporting = fileDetails(file), onClick = {})
        }
    }
}

/** Show "Options" panel: "Fix metadata", "Refresh metadata", "Hide", mark show as watched/unwatched. */
@Composable
internal fun ShowMorePanel(
    visible: Boolean,
    allWatched: Boolean,
    fixing: Boolean,
    onFixing: (Boolean) -> Unit,
    fix: FixMetadataUi,
    onFixed: () -> Unit,
    refresh: MetadataRefreshUi,
    onRefresh: () -> Unit,
    onHide: () -> Unit,
    onDismiss: () -> Unit,
    onToggleShowWatched: () -> Unit,
) {
    OptionsPanel(visible, fixing, onFixing, fix, onDismiss, onFixed) {
        item(key = "refresh") { RefreshMetadataItem(refresh, onRefresh) }
        item(key = "hide") { HideItem(MediaType.SHOW, fix.locked, onHide) }
        item(key = "watched") {
            PanelItem(
                stringResource(
                    if (allWatched) R.string.detail_mark_show_unwatched else R.string.detail_mark_show_watched,
                ),
                onToggleShowWatched,
            )
        }
    }
}

/** Choice of the version (file) to play. */
@Composable
internal fun VersionsPanel(
    visible: Boolean,
    files: List<FileRef>,
    onDismiss: () -> Unit,
    onPick: (FileRef) -> Unit,
) {
    SidePanel(visible = visible, fromStart = false, onDismiss = onDismiss) {
        PanelTitle(stringResource(R.string.detail_choose_version))
        files.forEach { file ->
            PanelItem(text = DetailLogic.fileName(file.path), supporting = fileDetails(file), onClick = { onPick(file) })
        }
    }
}

/** Episode panel (MENU or long press): play from start, mark watched/unwatched. */
@Composable
internal fun EpisodePanel(
    visible: Boolean,
    episode: EpisodeUi?,
    onDismiss: () -> Unit,
    onPlayFromStart: (EpisodeUi) -> Unit,
    onToggleWatched: (EpisodeUi) -> Unit,
) {
    val fmt = rememberFormatStrings()
    SidePanel(visible = visible && episode != null, fromStart = false, onDismiss = onDismiss) {
        if (episode != null) {
            PanelTitle(DetailLogic.episodeHeadline(episode, fmt))
            PanelItem(stringResource(R.string.detail_play_from_start), { onPlayFromStart(episode) })
            PanelItem(
                stringResource(if (episode.watched) R.string.detail_mark_unwatched else R.string.detail_mark_watched),
                { onToggleWatched(episode) },
            )
        }
    }
}

@Composable
internal fun Spinner(size: Dp, strokeWidth: Dp, color: Color = LocalContentColor.current) {
    val rotation = rememberInfiniteTransition(label = "spinner")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spinnerAngle")
    Canvas(Modifier.size(size).graphicsLayer { rotationZ = rotation.value }) {
        val stroke = strokeWidth.toPx()
        drawArc(
            color,
            startAngle = 0f,
            sweepAngle = 270f,
            useCenter = false,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(this.size.width - stroke, this.size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}
