package it.homecinema.tv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.SourceGraph
import it.homecinema.tv.ui.components.ConfirmDialog
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How far one press scrolls a message that does not fit. */
private const val SCROLL_STEP_PX = 160f

/** A button of a message page. */
internal class Choice(val label: Int, val onClick: () -> Unit)

/**
 * Adds a Plex source, or signs in again to [again]. [onSignedIn] saves what was chosen: while [saving] the screen
 * cannot be left, and [saveFailed] says it could not. [reportingOff]: the profile has already turned reporting off
 * for that source. Leaving the screen stops the sign-in.
 */
@Composable
fun PlexSignInScreen(
    again: PlexSource?,
    profileName: String,
    saving: Boolean,
    saveFailed: Boolean,
    reportingOff: (sourceId: String) -> Boolean,
    onSignedIn: (PlexSignedIn) -> Unit,
    onLeave: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current.applicationContext
    val flow = remember {
        PlexSignInFlow(
            SourceGraph.plexHttp(), SourceGraph.plexAuth(), again,
            savedSections = { machineId, accountId ->
                SourceGraph.repository(context).saved.value.mapNotNull { it.plex }
                    .firstOrNull { it.machineId == machineId && it.accountId == accountId }?.sections
            },
            awaitVisible = { lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) } },
        )
    }
    val step by flow.step.collectAsState()
    val scope = rememberCoroutineScope()
    val running = remember { arrayOfNulls<Job>(1) }
    val focus = remember { FocusRequester() }

    /** One request at a time: a double OK starts nothing more. */
    fun start(block: suspend () -> Unit) {
        if (running[0]?.isActive != true) running[0] = scope.launch { block() }
    }

    fun run() = start { flow.run() }

    // A new source is saved only after the notice on what the profile will see; signing in again needs none.
    var accepted by remember { mutableStateOf(again != null) }
    (step as? PlexStep.Done)?.let { done ->
        if (accepted) {
            LaunchedEffect(done) { onSignedIn(done.result) }
        } else {
            ConfirmDialog(
                title = stringResource(R.string.plex_use_title, plexName(done.result.source.serverName), profileName),
                body = stringResource(
                    if (reportingOff(done.result.source.id)) {
                        R.string.plex_use_body_new_off
                    } else {
                        R.string.plex_use_body_new
                    },
                    profileName,
                ),
                confirm = stringResource(R.string.plex_use_confirm),
                cancel = stringResource(R.string.cancel),
                onConfirm = { accepted = true },
                onCancel = onLeave,
            )
        }
    }

    val title = again?.let { plexName(it.serverName) } ?: stringResource(R.string.source_add_plex)
    val cancel = Choice(R.string.cancel, onLeave)
    val retry = Choice(R.string.retry, ::run)

    val busy = saving && step is PlexStep.Done
    // Registered after the app's own handler, so it wins: a save is not left half way.
    BackHandler(enabled = busy) {}

    // A new page for each kind of step, so that the focus goes to it again.
    key(step::class, saveFailed) {
        when (val s = step) {
            PlexStep.Start -> if (again == null) {
                Message(
                    title,
                    stringResource(R.string.plex_intro_title),
                    listOf(
                        stringResource(R.string.plex_intro_code),
                        stringResource(R.string.plex_intro_server),
                        stringResource(R.string.plex_intro_data, profileName),
                        stringResource(R.string.plex_intro_tmdb),
                    ),
                    listOf(Choice(R.string.local_continue, ::run), Choice(R.string.local_not_now, onLeave)),
                    focus,
                )
            } else {
                Message(
                    title,
                    stringResource(R.string.plex_again_title),
                    listOf(stringResource(R.string.plex_again_why), stringResource(R.string.plex_again_kept)),
                    listOf(Choice(R.string.plex_again_button, ::run), Choice(R.string.local_not_now, onLeave)),
                    focus,
                )
            }
            PlexStep.Working, is PlexStep.Done -> if (saveFailed && s is PlexStep.Done) {
                Message(
                    title,
                    stringResource(R.string.plex_save_failed_title),
                    listOf(
                        stringResource(
                            if (again == null) R.string.plex_save_failed_body else R.string.plex_again_save_failed_body,
                        ),
                    ),
                    listOf(Choice(R.string.retry) { onSignedIn(s.result) }, cancel),
                    focus,
                )
            } else {
                val choices = if (busy) emptyList() else listOf(cancel)
                Message(title, stringResource(R.string.plex_connecting), emptyList(), choices, focus)
            }
            is PlexStep.Code -> Unit // below: its text changes every second
            PlexStep.Expired -> Message(
                title,
                stringResource(R.string.plex_expired_title),
                listOf(stringResource(R.string.plex_expired_body)),
                listOf(Choice(R.string.plex_new_code, ::run), cancel),
                focus,
            )
            PlexStep.Offline -> Message(
                title,
                stringResource(R.string.plex_offline_title),
                listOf(stringResource(R.string.plex_offline_body)),
                listOf(retry, cancel),
                focus,
            )
            PlexStep.Failed -> Message(
                title,
                stringResource(R.string.plex_failed_title),
                listOf(stringResource(R.string.plex_failed_body)),
                listOf(retry, cancel),
                focus,
            )
            PlexStep.NoServer -> Message(
                title,
                stringResource(
                    if (again == null) R.string.plex_no_server_title else R.string.plex_again_no_server_title,
                ),
                listOf(
                    if (again == null) {
                        stringResource(R.string.plex_no_server_body)
                    } else {
                        stringResource(R.string.plex_again_no_server_body, plexName(again.serverName))
                    },
                ),
                listOf(retry, cancel),
                focus,
            )
            is PlexStep.Unreachable -> Message(
                title,
                stringResource(R.string.plex_unreachable_title),
                listOf(
                    stringResource(R.string.plex_unreachable_body, plexName(s.serverName)),
                    stringResource(R.string.plex_unreachable_check),
                ),
                listOf(retry, cancel),
                focus,
            )
            is PlexStep.NoLibraries -> Message(
                title,
                stringResource(R.string.plex_no_libraries_title),
                listOf(stringResource(R.string.plex_no_libraries_body, plexName(s.serverName))),
                listOf(retry, cancel),
                focus,
            )
            PlexStep.OtherAccount -> Message(
                title,
                stringResource(R.string.plex_other_account_title),
                listOf(stringResource(R.string.plex_other_account_body)),
                listOf(Choice(R.string.plex_new_code, ::run), cancel),
                focus,
            )
            is PlexStep.Servers -> ServerChoice(s.rows, focus) { id -> start { flow.pick(id) } }
            is PlexStep.Libraries -> LibraryChoicePage(
                serverName = plexName(s.serverName),
                choice = s.choice,
                notes = emptyList(),
                focus = focus,
                onToggle = flow::toggle,
                onContinue = flow::confirmLibraries,
            )
        }
    }
    (step as? PlexStep.Code)?.let { CodePage(title, it, focus, onLeave) }
    // The only button of the waiting pages may take the focus before it can show it.
    InitialFocus(
        focus,
        key = step::class to saveFailed,
        reset = step is PlexStep.Code || step is PlexStep.Working,
    )
}

/**
 * Heading, text and buttons, the first of them focused. A [scrollable] text that does not fit is scrolled with Up
 * and Down while the buttons stay. [extra] comes after the text.
 */
@Composable
internal fun Message(
    title: String,
    heading: String,
    body: List<String>,
    choices: List<Choice>,
    focus: FocusRequester,
    scrollable: Boolean = false,
    extra: (@Composable () -> Unit)? = null,
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    ScreenScaffold(title, titleMaxLines = 1) {
        Column(Modifier.padding(horizontal = 16.dp).widthIn(max = 720.dp)) {
            Column(if (scrollable) Modifier.weight(1f, fill = false).verticalScroll(scroll) else Modifier) {
                Text(heading, style = MaterialTheme.typography.titleLarge, color = Light)
                body.forEach { paragraph ->
                    Spacer(Modifier.height(10.dp))
                    Text(paragraph, style = MaterialTheme.typography.bodyLarge, color = Light.copy(alpha = 0.8f))
                }
                extra?.invoke()
            }
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.onPreviewKeyEvent { event ->
                    val direction = when (event.key) {
                        Key.DirectionUp -> -1
                        Key.DirectionDown -> 1
                        else -> 0
                    }
                    if (!scrollable || direction == 0) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown) {
                        scope.launch { scroll.animateScrollBy(direction * SCROLL_STEP_PX) }
                    }
                    true
                },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                choices.forEachIndexed { index, choice ->
                    PillButton(
                        text = stringResource(choice.label),
                        icon = null,
                        onClick = choice.onClick,
                        modifier = if (index == 0) Modifier.focusRequester(focus) else Modifier,
                        primary = index == 0,
                    )
                }
            }
        }
    }
}

@Composable
private fun CodePage(title: String, code: PlexStep.Code, focus: FocusRequester, onCancel: () -> Unit) {
    val soft = Light.copy(alpha = 0.8f)
    ScreenScaffold(title, titleMaxLines = 1) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.plex_code_open), style = MaterialTheme.typography.bodyLarge, color = soft)
            Spacer(Modifier.height(8.dp))
            Text(
                "plex.tv/link",
                style = MaterialTheme.typography.headlineLarge.copy(fontSize = 34.sp, fontWeight = FontWeight.Bold),
                color = Light,
            )
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.plex_code_enter), style = MaterialTheme.typography.bodyLarge, color = soft)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val shape = RoundedCornerShape(14.dp)
                code.code.forEach { char ->
                    Box(
                        Modifier
                            .size(width = 76.dp, height = 96.dp)
                            .background(MaterialTheme.colorScheme.surface, shape)
                            .border(GlassStrokeWidth, GlassStroke, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            char.toString(),
                            style = MaterialTheme.typography.displayMedium.copy(
                                fontSize = 48.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = Light,
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            val left = "%d:%02d".format(Locale.ROOT, code.remainingS / 60, code.remainingS % 60)
            Text(
                stringResource(R.string.plex_code_waiting, left),
                style = MaterialTheme.typography.bodyMedium,
                color = Light.copy(alpha = 0.6f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            PillButton(
                text = stringResource(R.string.cancel),
                icon = null,
                onClick = onCancel,
                modifier = Modifier.focusRequester(focus),
            )
        }
    }
}

/** Unreachable servers are listed last and cannot be picked. */
@Composable
private fun ServerChoice(rows: List<PlexServerRow>, focus: FocusRequester, onPick: (String) -> Unit) {
    ScreenScaffold(
        title = stringResource(R.string.plex_servers_title),
        subtitle = { SecondaryText(stringResource(R.string.plex_servers_subtitle)) },
    ) {
        LazyColumn(Modifier.fillMaxWidth()) {
            itemsIndexed(rows, key = { _, row -> row.machineId }) { index, row ->
                val whose = stringResource(if (row.owned) R.string.plex_server_owned else R.string.plex_server_shared)
                val where = stringResource(if (row.reachable) R.string.plex_server_here else R.string.plex_server_away)
                MenuRow(
                    label = plexName(row.name),
                    supporting = "$whose  ·  $where",
                    leadingIcon = R.drawable.ic_server,
                    enabled = row.reachable,
                    onClick = { onPick(row.machineId) },
                    modifier = if (index == 0) Modifier.focusRequester(focus) else Modifier,
                )
            }
        }
    }
}
