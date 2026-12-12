@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.detail

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.parse.TechTags
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.EpisodeUi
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
private fun PanelItem(
    text: String,
    onClick: () -> Unit,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        enabled = enabled,
        headlineContent = {
            Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = supporting?.let {
            { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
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

/**
 * Movie "..." panel (on the right): file information (focusable items, OK does nothing),
 * "Mark as unwatched" (if watched), "Clear progress" (if there is any), "Fix match"
 * disabled ("coming soon"). Back closes it ([onDismiss], handled by `SidePanel`).
 */
@Composable
internal fun MovieMorePanel(
    visible: Boolean,
    files: List<FileRef>,
    isWatched: Boolean,
    hasProgress: Boolean,
    onDismiss: () -> Unit,
    onMarkUnwatched: () -> Unit,
    onClearProgress: () -> Unit,
) {
    SidePanel(visible = visible, fromStart = false, onDismiss = onDismiss) {
        PanelTitle(stringResource(R.string.detail_file_info))
        files.forEach { file ->
            PanelItem(text = DetailLogic.fileName(file.path), supporting = fileDetails(file), onClick = {})
        }
        Spacer(Modifier.height(8.dp))
        if (isWatched) PanelItem(stringResource(R.string.detail_mark_unwatched), onMarkUnwatched)
        if (hasProgress) PanelItem(stringResource(R.string.detail_clear_progress), onClearProgress)
        FixMatchItem()
    }
}

/** Show "..." panel: mark show as watched/unwatched, fix match ("coming soon"). */
@Composable
internal fun ShowMorePanel(
    visible: Boolean,
    allWatched: Boolean,
    onDismiss: () -> Unit,
    onToggleShowWatched: () -> Unit,
) {
    SidePanel(visible = visible, fromStart = false, onDismiss = onDismiss) {
        PanelItem(
            stringResource(if (allWatched) R.string.detail_mark_show_unwatched else R.string.detail_mark_show_watched),
            onToggleShowWatched,
        )
        FixMatchItem()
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
private fun FixMatchItem() {
    PanelItem(
        text = stringResource(R.string.detail_fix_match),
        supporting = stringResource(R.string.detail_coming_soon),
        onClick = {},
        enabled = false,
    )
}
