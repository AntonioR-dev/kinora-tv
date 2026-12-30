@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import it.homecinema.tv.R
import it.homecinema.tv.library.TitleResult
import it.homecinema.tv.library.tmdb.SearchOutcome
import it.homecinema.tv.library.tmdb.TitleHit
import it.homecinema.tv.library.tmdb.TmdbImages
import it.homecinema.tv.ui.settings.TextEntryDialog
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Raised
import kotlinx.coroutines.Deferred

private const val MAX_QUERY = 200
private const val DIMMED = 0.45f

/** What "Fix metadata" needs of the title on the page. */
internal class FixMetadataUi(
    /** The guest sees the row, locked. */
    val locked: Boolean,
    /** The title and year read from the file, not the ones of the current match. */
    val fileTitle: String,
    val fileYear: Int?,
    /** The TMDb id in use. */
    val currentId: Int?,
    val search: suspend (String, Boolean) -> SearchOutcome,
    val apply: (Int) -> Deferred<TitleResult>,
    val reset: () -> Deferred<TitleResult>,
    val hasFix: suspend () -> Boolean,
    val openTmdbSettings: () -> Unit,
)

/**
 * The "Fix metadata" page of the Options panel. Focus: the search field while searching and when nothing is
 * found, the first result, or the button of an error. [onDone]: the title has been changed. [park] keeps the
 * focus inside the panel while what holds it is replaced.
 */
@Composable
internal fun ColumnScope.FixMetadataContent(
    ui: FixMetadataUi,
    park: () -> Unit,
    onDone: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(ui)
    val state = remember {
        FixMetadataState(
            scope = scope,
            initialQuery = if (ui.fileTitle.isBlank()) "" else listOfNotNull(ui.fileTitle, ui.fileYear).joinToString(" "),
            search = { query, automatic -> latest.search(query, automatic) },
            fix = { latest.apply(it) },
            reset = { latest.reset() },
            hasFix = { latest.hasFix() },
            beforeKeyPage = park,
        )
    }
    var typing by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val firstFocus = remember { FocusRequester() }
    val buttonFocus = remember { FocusRequester() }
    val phase = state.phase
    val busy = state.applying != null

    // Keyed on the search too: two searches may end in the same phase. What arrived while the dialog was open is
    // focused when it closes; closing it over an unchanged page moves nothing.
    var focused by remember { mutableStateOf<Pair<Int, SearchPhase>?>(null) }
    LaunchedEffect(state.searchNumber, phase, typing) {
        val page = state.searchNumber to phase
        if (typing || focused == page) return@LaunchedEffect
        // Two frames: the rows of a new list are composed by then.
        withFrameNanos { }
        withFrameNanos { }
        focused = page
        val target = when (phase) {
            is SearchPhase.Results -> firstFocus
            SearchPhase.NoKey, SearchPhase.InvalidKey, SearchPhase.Unreachable -> buttonFocus
            SearchPhase.Idle, SearchPhase.Loading, SearchPhase.Empty -> fieldFocus
        }
        runCatching { target.requestFocus() }
    }
    LaunchedEffect(state.done) { if (state.done) onDone() }

    Text(
        stringResource(R.string.detail_fix_metadata),
        style = MaterialTheme.typography.titleLarge,
        color = Light,
    )
    if (ui.fileTitle.isNotBlank()) {
        Text(
            stringResource(
                R.string.detail_fix_from_file,
                ui.fileYear?.let { "${ui.fileTitle} ($it)" } ?: ui.fileTitle,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (phase != SearchPhase.NoKey) {
        SearchField(
            query = state.query,
            enabled = !busy,
            onClick = { typing = true },
            modifier = Modifier.focusRequester(fieldFocus),
        )
    }
    state.failure?.let { failure ->
        Text(
            stringResource(
                when (failure) {
                    FixFailure.FAILED -> R.string.detail_fix_failed
                    FixFailure.RESET_FAILED -> R.string.detail_fix_reset_failed
                    FixFailure.NOT_SAVED -> R.string.detail_fix_not_saved
                },
            ),
            style = MaterialTheme.typography.titleSmall,
            color = Light,
        )
    }

    // A new list for each search, so that it starts from the first result.
    val list = remember(state.searchNumber) { LazyListState() }
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth(),
        state = list,
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (phase) {
            SearchPhase.Idle -> Unit
            SearchPhase.Loading -> item(key = "loading") {
                Centered {
                    // Outside a list row nothing gives it a content colour.
                    Spinner(36.dp, 3.dp, Light)
                    Spacer(Modifier.height(20.dp))
                    Message(stringResource(R.string.detail_fix_searching))
                }
            }
            is SearchPhase.Results -> itemsIndexed(phase.hits, key = { _, hit -> hit.id }) { index, hit ->
                val chosen = state.applying == Applying.Hit(hit.id)
                HitRow(
                    hit = hit,
                    inUse = hit.id == ui.currentId,
                    applying = chosen,
                    enabled = !busy || chosen,
                    onClick = { state.apply(hit.id) },
                    modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                )
            }
            SearchPhase.Empty -> item(key = "empty") {
                Centered {
                    Heading(stringResource(R.string.detail_fix_none_title))
                    Message(stringResource(R.string.detail_fix_none_text))
                }
            }
            SearchPhase.NoKey, SearchPhase.InvalidKey -> item(key = "key") {
                Centered {
                    val missing = phase == SearchPhase.NoKey
                    Heading(
                        stringResource(if (missing) R.string.detail_refresh_needs_key else R.string.detail_fix_invalid_title),
                    )
                    Message(
                        stringResource(if (missing) R.string.detail_fix_no_key_text else R.string.detail_fix_invalid_text),
                    )
                    Spacer(Modifier.height(20.dp))
                    Button(onClick = onOpenSettings, modifier = Modifier.focusRequester(buttonFocus)) {
                        Text(stringResource(R.string.detail_fix_open_settings))
                    }
                }
            }
            SearchPhase.Unreachable -> item(key = "unreachable") {
                Centered {
                    Heading(stringResource(R.string.detail_fix_unreachable_title))
                    Message(stringResource(R.string.detail_fix_unreachable_text))
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = {
                            // The button goes away: the focus must not fall on the page behind.
                            runCatching { fieldFocus.requestFocus() }
                            state.retry()
                        },
                        modifier = Modifier.focusRequester(buttonFocus),
                    ) {
                        Text(stringResource(R.string.detail_fix_retry))
                    }
                }
            }
        }
        // Also without results: a title fixed by id may have a file name that finds nothing.
        val listed = phase is SearchPhase.Results || phase == SearchPhase.Empty || phase == SearchPhase.Idle
        if (state.canReset && listed) {
            item(key = "reset") {
                val resetting = state.applying == Applying.Reset
                PanelItem(
                    text = stringResource(R.string.detail_fix_reset),
                    supporting = stringResource(R.string.detail_fix_reset_hint),
                    onClick = state::applyReset,
                    enabled = !busy || resetting,
                    icon = R.drawable.ic_restart,
                    busy = resetting,
                )
            }
        }
    }
    if (phase is SearchPhase.Results) {
        Text(
            stringResource(R.string.detail_fix_footer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (typing) {
        TextEntryDialog(
            label = stringResource(R.string.detail_fix_field),
            initial = state.query,
            secret = false,
            onConfirm = {
                typing = false
                state.submit(it)
            },
            onDismiss = { typing = false },
            keyboardType = KeyboardType.Text,
            maxLength = MAX_QUERY,
            hint = stringResource(R.string.detail_fix_examples),
        )
    }
}

/** The search text as a row: OK opens the dialog, so the remote is never trapped in a cursor. */
@Composable
private fun SearchField(query: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    ListItem(
        selected = false,
        onClick = { if (enabled) onClick() },
        modifier = modifier.focusProperties { canFocus = enabled },
        leadingContent = {
            Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.size(20.dp))
        },
        overlineContent = { Text(stringResource(R.string.detail_fix_field), maxLines = 1) },
        headlineContent = {
            Text(query, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        colors = rowColors(container = Raised),
    )
}

@Composable
private fun HitRow(
    hit: TitleHit,
    inUse: Boolean,
    applying: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.focusProperties { canFocus = enabled },
        leadingContent = {
            Box(
                Modifier
                    .size(40.dp, 60.dp)
                    .alpha(if (enabled) 1f else DIMMED)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Raised),
            ) {
                AsyncImage(
                    model = TmdbImages.posterTiny(hit.posterPath),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(40.dp, 60.dp),
                )
            }
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    hit.year?.let { "${hit.title} ($it)" } ?: hit.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (inUse) {
                    Spacer(Modifier.width(8.dp))
                    Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.detail_fix_in_use), style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        supportingContent = {
            if (applying) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spinner(12.dp, 1.5.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.detail_fix_applying), style = MaterialTheme.typography.bodySmall)
                }
            } else {
                val plot = hit.overview?.replace('\n', ' ') ?: stringResource(R.string.detail_fix_no_description)
                Text(
                    if (hit.foundById) stringResource(R.string.detail_fix_by_id, hit.id) + " · " + plot else plot,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        colors = rowColors(),
    )
}

@Composable
private fun rowColors(container: Color = Color.Transparent) = ListItemDefaults.colors(
    containerColor = container,
    contentColor = Light,
    focusedContainerColor = Light,
    focusedContentColor = Dark,
    pressedContainerColor = Light,
    pressedContentColor = Dark,
    disabledContainerColor = Color.Transparent,
    disabledContentColor = Light.copy(alpha = DIMMED),
)

@Composable
private fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = Light, textAlign = TextAlign.Center)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun Message(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}
