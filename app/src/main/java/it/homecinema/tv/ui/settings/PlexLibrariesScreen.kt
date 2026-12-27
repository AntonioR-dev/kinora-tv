package it.homecinema.tv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.SourceGraph
import it.homecinema.tv.ui.components.CheckboxRow
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Changes the libraries a saved Plex source reads. [onSave] receives the source as chosen: while [saving] the
 * screen cannot be left, and [saveFailed] says it could not be saved.
 */
@Composable
fun PlexLibrariesScreen(
    source: PlexSource,
    saving: Boolean,
    saveFailed: Boolean,
    onSave: (PlexSource) -> Unit,
    onSignInAgain: () -> Unit,
    onLeave: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val editor = remember { PlexLibraryEditor(SourceGraph.plexSession(context)::get, source) }
    val step by editor.step.collectAsState()
    val scope = rememberCoroutineScope()
    val running = remember { arrayOfNulls<Job>(1) }
    val focus = remember { FocusRequester() }

    /** One reading at a time. */
    fun load() {
        if (running[0]?.isActive != true) running[0] = scope.launch { editor.load() }
    }
    LaunchedEffect(Unit) { load() }

    // Registered after the app's own handler, so it wins: a save is not left half way.
    BackHandler(enabled = saving) {}

    val title = plexName(source.serverName)
    val cancel = Choice(R.string.cancel, onLeave)
    val retry = Choice(R.string.retry, ::load)

    // A new page for each kind of step, so that the focus goes to it again.
    key(step::class) {
        when (val s = step) {
            PlexLibrariesStep.Loading ->
                Message(title, stringResource(R.string.plex_connecting), emptyList(), listOf(cancel), focus)
            is PlexLibrariesStep.Choose -> LibraryChoicePage(
                serverName = title,
                choice = s.choice,
                notes = listOfNotNull(
                    if (s.gone) stringResource(R.string.plex_libraries_gone) else null,
                    if (saveFailed) stringResource(R.string.plex_libraries_save_failed) else null,
                ),
                focus = focus,
                onToggle = { if (!saving) editor.toggle(it) },
                onContinue = { if (!saving) editor.chosen()?.let(onSave) },
            )
            PlexLibrariesStep.Unreachable -> Message(
                title,
                stringResource(R.string.plex_unreachable_title),
                listOf(
                    stringResource(R.string.plex_unreachable_body, title),
                    stringResource(R.string.plex_unreachable_check),
                ),
                listOf(retry, cancel),
                focus,
            )
            PlexLibrariesStep.SignInExpired -> Message(
                title,
                stringResource(R.string.plex_again_title),
                listOf(stringResource(R.string.plex_again_why)),
                listOf(Choice(R.string.plex_again_button, onSignInAgain), cancel),
                focus,
            )
            PlexLibrariesStep.Failed -> Message(
                title,
                stringResource(R.string.plex_failed_title),
                listOf(stringResource(R.string.plex_failed_body)),
                listOf(retry, cancel),
                focus,
            )
            PlexLibrariesStep.NoLibraries -> Message(
                title,
                stringResource(R.string.plex_no_libraries_title),
                listOf(stringResource(R.string.plex_no_libraries_body, title)),
                listOf(retry, cancel),
                focus,
            )
        }
    }
    // The only button of the waiting page may take the focus before it can show it.
    InitialFocus(focus, key = step::class, reset = step is PlexLibrariesStep.Loading)
}

/** The libraries with their checkboxes, then "Continue", disabled with nothing checked. */
@Composable
internal fun LibraryChoicePage(
    serverName: String,
    choice: PlexLibraryChoice,
    notes: List<String>,
    focus: FocusRequester,
    onToggle: (key: String) -> Unit,
    onContinue: () -> Unit,
    /** Libraries that are listed and cannot be picked, with [mixedNote] under each. */
    mixed: List<String> = emptyList(),
    @StringRes mixedNote: Int? = null,
    @StringRes unsupportedNote: Int = R.string.plex_libraries_unsupported,
) {
    ScreenScaffold(
        title = stringResource(R.string.plex_libraries_title),
        subtitle = {
            SecondaryText(
                stringResource(R.string.plex_libraries_subtitle, serverName),
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) {
        LazyColumn(Modifier.fillMaxWidth()) {
            itemsIndexed(choice.rows, key = { _, row -> row.key }) { index, row ->
                val type = stringResource(if (row.movies) R.string.plex_library_movies else R.string.plex_library_shows)
                CheckboxRow(
                    label = row.title.ifBlank { type },
                    checked = row.key in choice.checked,
                    onCheckedChange = { onToggle(row.key) },
                    modifier = if (index == 0) Modifier.focusRequester(focus) else Modifier,
                    supporting = type,
                )
            }
            if (mixedNote != null) {
                items(mixed) { name ->
                    MenuRow(label = name, supporting = stringResource(mixedNote), enabled = false, onClick = {})
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                (listOf(stringResource(unsupportedNote)) + notes).forEach { note ->
                    Text(
                        note,
                        Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = Light.copy(alpha = 0.6f),
                    )
                }
                Spacer(Modifier.height(16.dp))
                PillButton(
                    text = stringResource(R.string.local_continue),
                    icon = null,
                    onClick = onContinue,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    primary = false,
                    enabled = choice.canContinue,
                )
            }
        }
    }
}
