package it.homecinema.tv.ui.settings

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.jellyfin.JellyfinAccountKey
import it.homecinema.tv.data.jellyfin.JellyfinAddress
import it.homecinema.tv.data.jellyfin.JellyfinSearch
import it.homecinema.tv.source.JellyfinSignInSaver
import it.homecinema.tv.source.JellyfinSource
import it.homecinema.tv.source.ServerType
import it.homecinema.tv.source.SourceGraph
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* The screens of a Jellyfin source: adding it and signing in again, its libraries, its server's new address. */

/** An address as it is shown: without the slash it ends with. */
internal fun shownAddress(address: JellyfinAddress): String = address.value.trimEnd('/')

/** As [shownAddress], in a table or a row, where the connection is told apart or does not matter. */
private fun shortAddress(address: JellyfinAddress): String = shownAddress(address).removePrefix("http://")

private suspend fun searchHome(context: Context): JellyfinSearch {
    val own = withContext(Dispatchers.IO) { ownAddress(context) }
    return SourceGraph.jellyfinDiscovery().find(own)
}

@Composable
private fun connectionName(address: JellyfinAddress): String =
    if (address.isHttps) "HTTPS" else stringResource(R.string.jellyfin_connection_http)

/** Signing in again adds nothing, so it says otherwise what was left as it was. */
private fun saveFailedBody(again: JellyfinSource?): Int =
    if (again == null) R.string.plex_save_failed_body else R.string.plex_again_save_failed_body

/** The server's name, or the server type's if it gave none. */
internal fun jellyfinName(serverName: String): String = serverName.ifBlank { ServerType.JELLYFIN.label }

/** Rows of a label and its value, after the heading of a [Message]. */
@Composable
private fun Table(rows: List<Pair<String, String>>) {
    Spacer(Modifier.height(10.dp))
    rows.forEach { (label, value) ->
        Row(Modifier.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                label,
                Modifier.width(150.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = Light.copy(alpha = 0.6f),
            )
            Text(value, style = MaterialTheme.typography.bodyLarge, color = Light)
        }
    }
}

@Composable
private fun AddressDialog(initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    TextEntryDialog(
        label = stringResource(R.string.jellyfin_address_label),
        initial = initial,
        secret = false,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        keyboardType = KeyboardType.Uri,
        hint = stringResource(R.string.jellyfin_address_hint),
    )
}

/** The message of a server whose certificate, or secure connection, was refused. */
@Composable
private fun UntrustedMessage(
    title: String,
    address: JellyfinAddress,
    certificate: Boolean,
    choices: List<Choice>,
    focus: FocusRequester,
) {
    Message(
        title,
        stringResource(if (certificate) R.string.jellyfin_cert_title else R.string.jellyfin_tls_title),
        listOf(
            stringResource(
                if (certificate) R.string.jellyfin_cert_body else R.string.jellyfin_tls_body,
                shownAddress(address),
            ),
            stringResource(R.string.jellyfin_cert_how),
        ),
        choices,
        focus,
        scrollable = true,
    )
}

/**
 * Adds a Jellyfin source, or signs in again to [again]. [onSignedIn] saves what was chosen with the saver that
 * holds its account: while [saving] the screen cannot be left, and [saveFailed] says it could not, the account
 * being given up then. Leaving the screen stops the sign-in.
 */
@Composable
fun JellyfinSignInScreen(
    again: JellyfinSource?,
    profileName: String,
    saving: Boolean,
    saveFailed: Boolean,
    onSignedIn: (JellyfinSignInSaver, JellyfinSource) -> Unit,
    onRetrySave: () -> Unit,
    onLeave: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current.applicationContext
    val saver = remember {
        JellyfinSignInSaver(
            SourceGraph.jellyfinAccounts(context),
            SourceGraph.jellyfinSession(context),
            SourceGraph.jellyfinCleaner(context),
            SourceGraph.repository(context),
        )
    }
    val flow = remember {
        val session = SourceGraph.jellyfinSession(context)
        JellyfinSignInFlow(
            SourceGraph.jellyfinHttp(),
            SourceGraph.jellyfinAuth(),
            SourceGraph.jellyfinAccounts(context),
            saver,
            server = { source, path, query -> session.request(source, path, query) },
            discovery = { searchHome(context) },
            deviceName = SourceGraph::deviceName,
            background = SourceGraph.background,
            again = again,
            savedSections = { serverId, userId ->
                SourceGraph.repository(context).saved.value.mapNotNull { it.jellyfin }
                    .firstOrNull { it.serverId == serverId && it.userId == userId }?.sections
            },
            awaitVisible = { lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) } },
        )
    }
    val step by flow.step.collectAsState()
    val scope = rememberCoroutineScope()
    val running = remember { arrayOfNulls<Job>(1) }
    val focus = remember { FocusRequester() }
    var typing by remember { mutableStateOf(false) }
    var lastTyped by remember { mutableStateOf("") }

    /** One request at a time: a double OK starts nothing more. */
    fun start(block: suspend () -> Unit) {
        if (running[0]?.isActive != true) running[0] = scope.launch { block() }
    }

    // What was running (a search, say) gives way to what was typed.
    fun submit(text: String) {
        typing = false
        lastTyped = text
        val previous = running[0]
        running[0] = scope.launch {
            previous?.cancelAndJoin()
            flow.typed(text)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val job = running[0]
            job?.cancel()
            // Outlives the screen: an account no source reads is logged out.
            SourceGraph.background.launch {
                job?.join()
                // Nothing to show a failure on, and it must not end the app: the next start cleans up.
                runCatching { flow.discard() }
            }
        }
    }

    val title = again?.let { jellyfinName(it.serverName) } ?: stringResource(R.string.source_add_jellyfin)
    val cancel = Choice(R.string.cancel, onLeave)
    val retry = Choice(R.string.retry) { start(flow::retry) }
    val search = Choice(R.string.jellyfin_search_again) { start(flow::search) }
    val type = Choice(R.string.jellyfin_type_address) { typing = true }
    val newCode = Choice(R.string.plex_new_code) { start(flow::retry) }

    (step as? JellyfinStep.Done)?.let { done ->
        LaunchedEffect(done) { onSignedIn(saver, done.source) }
    }

    val busy = saving && step is JellyfinStep.Done
    // Registered after the app's own handler, so they win: a save is not left half way, and "Back" from the
    // confirmation returns to where the server was picked.
    BackHandler(enabled = busy) {}
    BackHandler(enabled = step is JellyfinStep.Confirm) { flow.back() }

    // A new page for each kind of step, so that the focus goes to it again.
    key(step::class, saveFailed) {
        when (val s = step) {
            JellyfinStep.Start -> if (again == null) {
                Message(
                    title,
                    stringResource(R.string.jellyfin_intro_title),
                    listOf(
                        stringResource(R.string.jellyfin_intro_code),
                        stringResource(R.string.jellyfin_intro_server),
                        stringResource(R.string.jellyfin_intro_http),
                        stringResource(R.string.jellyfin_intro_data, profileName),
                        stringResource(R.string.plex_intro_tmdb),
                    ),
                    listOf(
                        Choice(R.string.local_continue) { start(flow::begin) },
                        Choice(R.string.local_not_now, onLeave),
                    ),
                    focus,
                    scrollable = true,
                )
            } else {
                Message(
                    title,
                    stringResource(R.string.jellyfin_again_title),
                    listOf(stringResource(R.string.jellyfin_again_why), stringResource(R.string.jellyfin_again_kept)),
                    listOf(
                        Choice(R.string.plex_again_button) { start(flow::begin) },
                        Choice(R.string.local_not_now, onLeave),
                    ),
                    focus,
                    scrollable = true,
                )
            }
            JellyfinStep.Searching -> Message(
                title,
                stringResource(R.string.jellyfin_searching),
                emptyList(),
                listOf(type),
                focus,
            )
            JellyfinStep.Working -> Message(
                title,
                stringResource(R.string.plex_connecting),
                emptyList(),
                listOf(cancel),
                focus,
            )
            is JellyfinStep.Done -> if (saveFailed) {
                Message(
                    title,
                    stringResource(R.string.plex_save_failed_title),
                    listOf(stringResource(saveFailedBody(again))),
                    // The account was given up: a new code is asked.
                    listOf(
                        Choice(R.string.retry) {
                            onRetrySave()
                            start(flow::retry)
                        },
                        cancel,
                    ),
                    focus,
                )
            } else {
                val choices = if (busy) emptyList() else listOf(cancel)
                Message(title, stringResource(R.string.plex_connecting), emptyList(), choices, focus)
            }
            is JellyfinStep.Servers -> ServerRows(s.rows, focus, flow::pick, { start(flow::search) }, { typing = true })
            JellyfinStep.NoServer -> Message(
                title,
                stringResource(R.string.jellyfin_none_title),
                listOf(stringResource(R.string.jellyfin_none_body)),
                listOf(type, search, cancel),
                focus,
                scrollable = true,
            )
            is JellyfinStep.Confirm -> Message(
                title,
                stringResource(R.string.jellyfin_confirm_title),
                emptyList(),
                listOf(
                    Choice(R.string.jellyfin_sign_in) { start(flow::signIn) },
                    Choice(R.string.jellyfin_back, flow::back),
                ),
                focus,
                scrollable = true,
            ) {
                Table(
                    listOf(
                        stringResource(R.string.jellyfin_label_name) to s.found.serverName,
                        stringResource(R.string.jellyfin_label_address) to shownAddress(s.found.address),
                        stringResource(R.string.jellyfin_label_version) to s.found.version,
                        stringResource(R.string.jellyfin_label_connection) to connectionName(s.found.address),
                    ),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.jellyfin_confirm_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Light.copy(alpha = 0.8f),
                )
            }
            is JellyfinStep.NotHome -> Message(
                title,
                stringResource(R.string.jellyfin_not_home_title),
                listOf(stringResource(R.string.jellyfin_not_home_body, s.host)),
                listOf(Choice(R.string.jellyfin_fix_address) { typing = true }, cancel),
                focus,
                scrollable = true,
            )
            is JellyfinStep.TooOld -> Message(
                title,
                stringResource(R.string.jellyfin_old_title),
                listOf(
                    stringResource(R.string.jellyfin_old_body, s.serverName, s.version),
                    stringResource(R.string.jellyfin_old_how),
                ),
                listOf(retry, cancel),
                focus,
                scrollable = true,
            )
            is JellyfinStep.Untrusted -> UntrustedMessage(
                title,
                s.address,
                s.certificate,
                listOf(Choice(R.string.jellyfin_change_address) { typing = true }, cancel),
                focus,
            )
            JellyfinStep.NoAnswer -> Message(
                title,
                stringResource(R.string.jellyfin_no_answer_title),
                listOf(stringResource(R.string.jellyfin_no_answer_body)),
                listOf(Choice(R.string.jellyfin_fix_address) { typing = true }, retry, cancel),
                focus,
                scrollable = true,
            )
            JellyfinStep.HttpsSaved -> Message(
                title,
                stringResource(R.string.jellyfin_https_title),
                listOf(stringResource(R.string.jellyfin_https_body)),
                listOf(type, cancel),
                focus,
                scrollable = true,
            )
            is JellyfinStep.Unreachable -> Message(
                title,
                stringResource(R.string.plex_play_unreachable_title),
                listOf(stringResource(R.string.jellyfin_unreachable_body, s.serverName)),
                // Signing in again, the server may have a new address: it is looked for there.
                if (again == null) listOf(retry, cancel) else listOf(retry, search, cancel),
                focus,
                scrollable = true,
            )
            is JellyfinStep.Code -> Unit // below: its text changes every second
            JellyfinStep.Expired -> Message(
                title,
                stringResource(R.string.plex_expired_title),
                listOf(stringResource(R.string.jellyfin_expired_body)),
                listOf(newCode, cancel),
                focus,
            )
            is JellyfinStep.Disabled -> Message(
                title,
                stringResource(R.string.jellyfin_disabled_title),
                listOf(
                    stringResource(R.string.jellyfin_disabled_body, s.serverName),
                    stringResource(R.string.jellyfin_disabled_how),
                ),
                listOf(retry, cancel),
                focus,
                scrollable = true,
            )
            is JellyfinStep.NotAllowed -> Message(
                title,
                stringResource(R.string.jellyfin_forbidden_title),
                listOf(stringResource(R.string.jellyfin_forbidden_body, s.serverName)),
                listOf(retry, cancel),
                focus,
                scrollable = true,
            )
            is JellyfinStep.WrongUser -> {
                val unknown = stringResource(R.string.jellyfin_user_unknown)
                val expected = s.expected.ifBlank { unknown }
                Message(
                    title,
                    stringResource(R.string.jellyfin_other_user_title),
                    listOf(
                        stringResource(R.string.jellyfin_other_user_body, s.approvedBy.ifBlank { unknown }, expected),
                        stringResource(R.string.jellyfin_other_user_how, expected),
                    ),
                    listOf(newCode, cancel),
                    focus,
                    scrollable = true,
                )
            }
            JellyfinStep.OtherServer -> Message(
                title,
                stringResource(R.string.jellyfin_other_server_title),
                listOf(stringResource(R.string.jellyfin_other_server_body)),
                if (again == null) listOf(retry, cancel) else listOf(type, search, cancel),
                focus,
                scrollable = true,
            )
            JellyfinStep.Failed, JellyfinStep.SaveFailed -> Message(
                title,
                stringResource(
                    if (s == JellyfinStep.SaveFailed) {
                        R.string.plex_save_failed_title
                    } else {
                        R.string.jellyfin_failed_title
                    },
                ),
                listOf(
                    stringResource(
                        if (s == JellyfinStep.SaveFailed) {
                            saveFailedBody(again)
                        } else {
                            R.string.plex_failed_body
                        },
                    ),
                ),
                listOf(retry, cancel),
                focus,
                scrollable = true,
            )
            is JellyfinStep.Libraries -> LibraryChoicePage(
                serverName = jellyfinName(s.serverName),
                choice = s.choice,
                notes = emptyList(),
                focus = focus,
                onToggle = flow::toggle,
                onContinue = flow::confirmLibraries,
                mixed = s.mixed,
                mixedNote = R.string.jellyfin_libraries_mixed,
                unsupportedNote = R.string.jellyfin_libraries_unsupported,
            )
            is JellyfinStep.NoLibraries -> Message(
                title,
                stringResource(R.string.plex_no_libraries_title),
                listOf(stringResource(R.string.plex_no_libraries_body, s.serverName)),
                listOf(retry, cancel),
                focus,
            )
        }
    }
    (step as? JellyfinStep.Code)?.let { JellyfinCodePage(title, it, { flow.remainingS(it) }, focus, onLeave) }
    if (typing) {
        AddressDialog(lastTyped, ::submit) { typing = false }
    }
    // The only button of the waiting pages may take the focus before it can show it. Again after the dialog.
    InitialFocus(
        focus,
        key = Triple(step::class, saveFailed, typing),
        enabled = !typing,
        reset = step is JellyfinStep.Code || step is JellyfinStep.Working || step is JellyfinStep.Searching,
    )
}

/** The servers found, then "Search again" and "Type the address". */
@Composable
private fun ServerRows(
    rows: List<JellyfinServerRow>,
    focus: FocusRequester,
    onPick: (JellyfinServerRow) -> Unit,
    onSearch: () -> Unit,
    onType: () -> Unit,
) {
    ScreenScaffold(
        title = stringResource(R.string.plex_servers_title),
        subtitle = { SecondaryText(stringResource(R.string.jellyfin_servers_subtitle)) },
    ) {
        LazyColumn(Modifier.fillMaxWidth()) {
            itemsIndexed(rows) { index, row ->
                val refused = row.found == null
                MenuRow(
                    label = row.name,
                    supporting = if (refused) {
                        shortAddress(row.address) + "  ·  " + stringResource(
                            if (row.certificate) R.string.jellyfin_cert_title else R.string.jellyfin_tls_title,
                        )
                    } else {
                        shortAddress(row.address)
                    },
                    leadingIcon = R.drawable.ic_server,
                    onClick = { onPick(row) },
                    modifier = if (index == 0) Modifier.focusRequester(focus) else Modifier,
                )
            }
            item {
                Spacer(Modifier.height(12.dp))
                MenuRow(label = stringResource(R.string.jellyfin_search_again), onClick = onSearch)
                MenuRow(label = stringResource(R.string.jellyfin_type_address), onClick = onType)
            }
        }
    }
}

/**
 * Changes the libraries a saved Jellyfin source reads. [onSave] receives the source as chosen: while [saving] the
 * screen cannot be left, and [saveFailed] says it could not be saved.
 */
@Composable
fun JellyfinLibrariesScreen(
    source: JellyfinSource,
    saving: Boolean,
    saveFailed: Boolean,
    onSave: (JellyfinSource) -> Unit,
    onSignInAgain: () -> Unit,
    onAddress: () -> Unit,
    onLeave: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val editor = remember {
        val session = SourceGraph.jellyfinSession(context)
        JellyfinLibraryEditor({ from, path, query -> session.request(from, path, query) }, source)
    }
    val step by editor.step.collectAsState()
    val scope = rememberCoroutineScope()
    val running = remember { arrayOfNulls<Job>(1) }
    val focus = remember { FocusRequester() }

    /** One reading at a time. */
    fun load() {
        if (running[0]?.isActive != true) running[0] = scope.launch { editor.load() }
    }
    // Also on the way back from a new address.
    LaunchedEffect(Unit) { load() }

    BackHandler(enabled = saving) {}

    val title = jellyfinName(source.serverName)
    val cancel = Choice(R.string.cancel, onLeave)
    val retry = Choice(R.string.retry, ::load)

    key(step::class) {
        when (val s = step) {
            JellyfinLibrariesStep.Loading ->
                Message(title, stringResource(R.string.plex_connecting), emptyList(), listOf(cancel), focus)
            is JellyfinLibrariesStep.Choose -> LibraryChoicePage(
                serverName = title,
                choice = s.choice,
                notes = listOfNotNull(
                    if (s.gone) stringResource(R.string.plex_libraries_gone) else null,
                    if (saveFailed) stringResource(R.string.plex_libraries_save_failed) else null,
                ),
                focus = focus,
                onToggle = { if (!saving) editor.toggle(it) },
                onContinue = { if (!saving) editor.chosen()?.let(onSave) },
                mixed = s.mixed,
                mixedNote = R.string.jellyfin_libraries_mixed,
                unsupportedNote = R.string.jellyfin_libraries_unsupported,
            )
            JellyfinLibrariesStep.Unreachable -> Message(
                title,
                stringResource(R.string.plex_play_unreachable_title),
                listOf(stringResource(R.string.jellyfin_unreachable_body, title)),
                listOf(retry, Choice(R.string.jellyfin_find_server, onAddress), cancel),
                focus,
                scrollable = true,
            )
            JellyfinLibrariesStep.SignInExpired -> Message(
                title,
                stringResource(R.string.jellyfin_again_title),
                listOf(stringResource(R.string.jellyfin_again_why)),
                listOf(Choice(R.string.plex_again_button, onSignInAgain), cancel),
                focus,
                scrollable = true,
            )
            JellyfinLibrariesStep.Failed -> Message(
                title,
                stringResource(R.string.jellyfin_failed_title),
                listOf(stringResource(R.string.plex_failed_body)),
                listOf(retry, cancel),
                focus,
            )
            JellyfinLibrariesStep.NoLibraries -> Message(
                title,
                stringResource(R.string.plex_no_libraries_title),
                listOf(stringResource(R.string.plex_no_libraries_body, title)),
                listOf(retry, cancel),
                focus,
            )
        }
    }
    InitialFocus(focus, key = step::class, reset = step is JellyfinLibrariesStep.Loading)
}

/**
 * Looks for the server of [source] at a new address, which is used only once accepted: [onMoved] then.
 */
@Composable
fun JellyfinAddressScreen(
    source: JellyfinSource,
    onMoved: () -> Unit,
    onSignInAgain: () -> Unit,
    onLeave: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val flow = remember {
        JellyfinAddressFlow(
            SourceGraph.jellyfinSession(context),
            discovery = { searchHome(context) },
            savedAddress = {
                val key = JellyfinAccountKey(source.serverId, source.userId)
                SourceGraph.jellyfinAccounts(context).load().firstOrNull { it.key == key }?.addresses?.firstOrNull()
            },
            source = source,
        )
    }
    val step by flow.step.collectAsState()
    val scope = rememberCoroutineScope()
    val running = remember { arrayOfNulls<Job>(1) }
    val focus = remember { FocusRequester() }
    var typing by remember { mutableStateOf(false) }
    var lastTyped by remember { mutableStateOf("") }

    fun start(block: suspend () -> Unit) {
        if (running[0]?.isActive != true) running[0] = scope.launch { block() }
    }

    fun submit(text: String) {
        typing = false
        lastTyped = text
        val previous = running[0]
        running[0] = scope.launch {
            previous?.cancelAndJoin()
            flow.typed(text)
        }
    }
    LaunchedEffect(Unit) { start(flow::search) }

    val title = jellyfinName(source.serverName)
    val cancel = Choice(R.string.cancel, onLeave)
    val retry = Choice(R.string.retry) { start(flow::retry) }
    val type = Choice(R.string.jellyfin_type_address) { typing = true }

    if (step == JellyfinAddressStep.Done) LaunchedEffect(Unit) { onMoved() }

    key(step::class) {
        @Composable
        fun failure(heading: Int, body: String, vararg choices: Choice) =
            Message(title, stringResource(heading), listOf(body), choices.toList(), focus, scrollable = true)

        when (val s = step) {
            JellyfinAddressStep.Searching ->
                Message(title, stringResource(R.string.jellyfin_searching), emptyList(), listOf(type, cancel), focus)
            JellyfinAddressStep.Working, JellyfinAddressStep.Done ->
                Message(title, stringResource(R.string.plex_connecting), emptyList(), listOf(cancel), focus)
            is JellyfinAddressStep.Found -> Message(
                title,
                stringResource(R.string.jellyfin_moved_title),
                emptyList(),
                // "Not now" first: the sign-in moves only if asked to.
                listOf(
                    Choice(R.string.local_not_now, onLeave),
                    Choice(R.string.jellyfin_use_new) { start(flow::confirm) },
                ),
                focus,
                scrollable = true,
            ) {
                val to = s.move.found.address
                Table(
                    listOf(
                        stringResource(R.string.jellyfin_label_before) to shownAddress(s.before),
                        stringResource(R.string.jellyfin_label_found) to shownAddress(to),
                        stringResource(R.string.jellyfin_label_connection) to connectionName(to),
                    ),
                )
                listOf(R.string.jellyfin_moved_check, R.string.jellyfin_moved_token).forEach { note ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(note),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Light.copy(alpha = 0.8f),
                    )
                }
            }
            is JellyfinAddressStep.SameAddress -> failure(
                R.string.jellyfin_same_title,
                stringResource(R.string.jellyfin_same_body, shownAddress(s.address)),
                Choice(R.string.jellyfin_understood, onLeave), type,
            )
            JellyfinAddressStep.NotFound -> failure(
                R.string.jellyfin_none_title, stringResource(R.string.jellyfin_none_body), type, retry, cancel,
            )
            is JellyfinAddressStep.NotHome -> failure(
                R.string.jellyfin_not_home_title, stringResource(R.string.jellyfin_not_home_body, s.host),
                type, cancel,
            )
            is JellyfinAddressStep.Untrusted ->
                UntrustedMessage(title, s.address, s.certificate, listOf(type, cancel), focus)
            JellyfinAddressStep.NoAnswer -> failure(
                R.string.jellyfin_no_answer_title, stringResource(R.string.jellyfin_no_answer_body),
                type, retry, cancel,
            )
            JellyfinAddressStep.HttpsSaved -> failure(
                R.string.jellyfin_https_title, stringResource(R.string.jellyfin_https_body), type, cancel,
            )
            JellyfinAddressStep.OtherServer -> failure(
                R.string.jellyfin_other_server_title, stringResource(R.string.jellyfin_other_server_body),
                type, cancel,
            )
            JellyfinAddressStep.SignInExpired -> failure(
                R.string.jellyfin_again_title, stringResource(R.string.jellyfin_again_why),
                Choice(R.string.plex_again_button, onSignInAgain), cancel,
            )
            JellyfinAddressStep.Failed -> failure(
                R.string.jellyfin_failed_title, stringResource(R.string.plex_failed_body), retry, type, cancel,
            )
        }
    }
    if (typing) {
        AddressDialog(lastTyped, ::submit) { typing = false }
    }
    InitialFocus(
        focus,
        key = step::class to typing,
        enabled = !typing,
        reset = step == JellyfinAddressStep.Searching || step == JellyfinAddressStep.Working,
    )
}

/** The notice after a source was removed while its server did not answer the logout. */
@Composable
fun JellyfinNotToldScreen(serverName: String, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    Message(
        stringResource(R.string.jellyfin_removed_title),
        stringResource(R.string.jellyfin_not_told_title),
        listOf(
            stringResource(R.string.jellyfin_not_told_body, serverName),
            stringResource(R.string.jellyfin_not_told_how),
        ),
        listOf(Choice(R.string.jellyfin_understood, onClose)),
        focus,
        scrollable = true,
    )
    InitialFocus(focus)
}
