package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.jellyfin.JellyfinAccount
import it.homecinema.tv.data.jellyfin.JellyfinAccountKey
import it.homecinema.tv.data.jellyfin.JellyfinAccountStore
import it.homecinema.tv.data.jellyfin.JellyfinAddress
import it.homecinema.tv.data.jellyfin.JellyfinAuth
import it.homecinema.tv.data.jellyfin.JellyfinException
import it.homecinema.tv.data.jellyfin.JellyfinFound
import it.homecinema.tv.data.jellyfin.JellyfinGet
import it.homecinema.tv.data.jellyfin.JellyfinHttp
import it.homecinema.tv.data.jellyfin.JellyfinQuickConnect
import it.homecinema.tv.data.jellyfin.JellyfinRefused
import it.homecinema.tv.data.jellyfin.JellyfinSearch
import it.homecinema.tv.data.jellyfin.JellyfinSignInStart
import it.homecinema.tv.data.jellyfin.JellyfinSignInState
import it.homecinema.tv.data.jellyfin.JellyfinViews
import it.homecinema.tv.data.jellyfin.decoded
import it.homecinema.tv.source.JellyfinSignInSaver
import it.homecinema.tv.source.JellyfinSource
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/*
 * Finding a Jellyfin server, signing in with Quick Connect and picking its libraries (tested on the JVM). The
 * account is saved as soon as it is signed in, since the libraries are listed with it: [JellyfinSignInFlow.discard]
 * gives it up. No state here may put a code, address, host, user or server name in a `toString()`.
 */

/** A server of the search: one that answered, or one whose certificate was refused. */
class JellyfinServerRow(val name: String, val address: JellyfinAddress, val found: JellyfinFound?, val certificate: Boolean) {
    override fun toString() = "JellyfinServerRow"
}

sealed interface JellyfinStep {
    /** The explanation before anything is asked of a server. */
    data object Start : JellyfinStep

    data object Searching : JellyfinStep

    class Servers(val rows: List<JellyfinServerRow>) : JellyfinStep {
        override fun toString() = "Servers"
    }

    data object NoServer : JellyfinStep

    data object Working : JellyfinStep

    class Confirm(val found: JellyfinFound) : JellyfinStep {
        override fun toString() = "Confirm"
    }

    /** The typed address is not on the home network. */
    class NotHome(val host: String) : JellyfinStep {
        override fun toString() = "NotHome"
    }

    class TooOld(val serverName: String, val version: String) : JellyfinStep {
        override fun toString() = "TooOld"
    }

    /** [certificate]: the certificate was refused, else the secure connection as a whole. */
    class Untrusted(val address: JellyfinAddress, val certificate: Boolean) : JellyfinStep {
        override fun toString() = "Untrusted"
    }

    /** Nothing that is a Jellyfin server answered what was typed. */
    data object NoAnswer : JellyfinStep

    /** A server signed in to over HTTPS was found over HTTP, which was not typed. */
    data object HttpsSaved : JellyfinStep

    class Unreachable(val serverName: String) : JellyfinStep {
        override fun toString() = "Unreachable"
    }

    /** [deadlineMs] is on the flow's clock: see [JellyfinSignInFlow.remainingS]. */
    class Code(val code: String, val deadlineMs: Long, val serverName: String, val address: JellyfinAddress) :
        JellyfinStep {
        override fun toString() = "Code"
    }

    data object Expired : JellyfinStep

    class Disabled(val serverName: String) : JellyfinStep {
        override fun toString() = "Disabled"
    }

    class NotAllowed(val serverName: String) : JellyfinStep {
        override fun toString() = "NotAllowed"
    }

    class WrongUser(val approvedBy: String, val expected: String) : JellyfinStep {
        override fun toString() = "WrongUser"
    }

    data object OtherServer : JellyfinStep

    data object Failed : JellyfinStep

    data object SaveFailed : JellyfinStep

    /** [mixed]: the names of the mixed libraries, which cannot be picked. */
    class Libraries(val serverName: String, val choice: PlexLibraryChoice, val mixed: List<String>) : JellyfinStep {
        override fun toString() = "Libraries"
    }

    class NoLibraries(val serverName: String) : JellyfinStep {
        override fun toString() = "NoLibraries"
    }

    /** Signed in. A new source is not chosen yet: see [JellyfinSignInSaver.choose]. */
    class Done(val source: JellyfinSource) : JellyfinStep {
        override fun toString() = "Done"
    }
}

/**
 * [again]: the source to sign in again to; null to add one. [saver] is one for this flow. A code given up is
 * abandoned in [background], which outlives the screen. [awaitVisible] returns once the screen is in sight: the
 * server is not asked while it is not. [savedSections]: the libraries of the source already saved for that server
 * and user, null if there is none. [clock] is a monotonic time in milliseconds.
 */
class JellyfinSignInFlow(
    private val http: JellyfinHttp,
    private val auth: JellyfinAuth,
    private val accounts: JellyfinAccountStore,
    private val saver: JellyfinSignInSaver,
    private val server: JellyfinGet,
    private val discovery: suspend () -> JellyfinSearch,
    private val deviceName: () -> String,
    private val background: CoroutineScope,
    private val again: JellyfinSource? = null,
    private val savedSections: (serverId: String, userId: String) -> Set<String>? = { _, _ -> null },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val awaitVisible: suspend () -> Unit = {},
    private val wait: suspend (ms: Long) -> Unit = { delay(it) },
) {
    private val _step = MutableStateFlow<JellyfinStep>(JellyfinStep.Start)
    val step: StateFlow<JellyfinStep> = _step.asStateFlow()

    /** What "try again" does: the last thing that was tried. */
    private var last: suspend () -> Unit = {}

    /** Where "Back" returns from the confirmation of a server. */
    private var beforeConfirm: JellyfinStep = JellyfinStep.Start

    /** The user typed `http://` for the server being signed in to. */
    private var httpAsked = false

    /** The server and user signed in, while their libraries are picked. */
    private var signedIn: Pair<JellyfinFound, String>? = null

    /** From the explanation: the search, or for [again] the code at the saved address. */
    suspend fun begin() {
        if (again == null) search() else reconnect()
    }

    suspend fun retry() = last()

    /** Looks for servers on the home network; signing in again, only for the source's. */
    suspend fun search() {
        last = ::search
        httpAsked = false
        _step.value = JellyfinStep.Searching
        val result = discovery()
        val found = result.servers
            .filter { again == null || it.serverId == again.serverId }
            .map { JellyfinServerRow(it.serverName, it.address, it, certificate = false) }
        // Signing in again, another server's certificate says nothing about the source's.
        val refused = result.refused.filter { again == null || it.serverId == again.serverId }.map(::refusedRow)
        _step.value = when {
            found.isEmpty() && refused.isNotEmpty() -> untrusted(refused.first())
            found.isEmpty() -> JellyfinStep.NoServer
            else -> JellyfinStep.Servers(found + refused)
        }
    }

    private fun refusedRow(refused: JellyfinRefused) = JellyfinServerRow(
        refused.serverName, refused.address, null, refused.kind == JellyfinException.Kind.CERTIFICATE,
    )

    private fun untrusted(row: JellyfinServerRow) = JellyfinStep.Untrusted(row.address, row.certificate)

    /** One of the rows of [JellyfinStep.Servers]. */
    fun pick(row: JellyfinServerRow) {
        val found = row.found
        if (found == null) {
            _step.value = untrusted(row)
        } else {
            httpAsked = false
            confirm(found)
        }
    }

    /** What the user typed in the address field. */
    suspend fun typed(text: String) {
        last = { typed(text) }
        httpAsked = text.trim().startsWith("http://", ignoreCase = true)
        val candidates = JellyfinAddress.typed(text)
        if (candidates.isEmpty()) {
            _step.value = JellyfinStep.NoAnswer
            return
        }
        val before = _step.value.takeIf { it is JellyfinStep.Servers || it is JellyfinStep.NoServer }
        _step.value = JellyfinStep.Working
        var refused: JellyfinAddress? = null
        val found = try {
            http.find(candidates, again?.serverId, onRefused = { refused = it })
        } catch (e: JellyfinException) {
            _step.value = when (e.kind) {
                JellyfinException.Kind.NOT_PRIVATE -> JellyfinStep.NotHome(candidates.first().url.host)
                JellyfinException.Kind.CERTIFICATE, JellyfinException.Kind.TLS -> JellyfinStep.Untrusted(
                    refused ?: candidates.first(), e.kind == JellyfinException.Kind.CERTIFICATE,
                )
                JellyfinException.Kind.OTHER_SERVER -> JellyfinStep.OtherServer
                else -> JellyfinStep.NoAnswer
            }
            return
        }
        if (before != null) _step.value = before
        confirm(found)
    }

    private fun confirm(found: JellyfinFound) {
        if (!JellyfinAuth.isSupported(found.version)) {
            _step.value = JellyfinStep.TooOld(found.serverName, found.version)
            return
        }
        beforeConfirm = _step.value.takeIf { it is JellyfinStep.Servers || it is JellyfinStep.NoServer }
            ?: JellyfinStep.Start
        _step.value = JellyfinStep.Confirm(found)
    }

    /** "Back" from the confirmation of a server. */
    fun back() {
        if (_step.value is JellyfinStep.Confirm) _step.value = beforeConfirm
    }

    /** "Sign in" on the confirmation of a server. */
    suspend fun signIn() {
        val found = (_step.value as? JellyfinStep.Confirm)?.found ?: return
        askCode(found)
    }

    /** Signing in again: the code at the saved address, or a search if there is none. */
    private suspend fun reconnect() {
        val source = checkNotNull(again)
        last = ::reconnect
        _step.value = JellyfinStep.Working
        val saved = load() ?: return
        val address = saved.firstOrNull { it.key == keyOf(source) }?.addresses?.firstOrNull()
        if (address == null) {
            search()
            return
        }
        val found = try {
            http.find(listOf(address), source.serverId)
        } catch (e: JellyfinException) {
            _step.value = when (e.kind) {
                JellyfinException.Kind.CERTIFICATE -> JellyfinStep.Untrusted(address, certificate = true)
                JellyfinException.Kind.TLS -> JellyfinStep.Untrusted(address, certificate = false)
                JellyfinException.Kind.OTHER_SERVER -> JellyfinStep.OtherServer
                else -> JellyfinStep.Unreachable(source.serverName)
            }
            return
        }
        if (!JellyfinAuth.isSupported(found.version)) {
            _step.value = JellyfinStep.TooOld(found.serverName, found.version)
            return
        }
        askCode(found)
    }

    private fun keyOf(source: JellyfinSource) = JellyfinAccountKey(source.serverId, source.userId)

    /** The saved accounts; null, with the failure shown, if they cannot be read. */
    private suspend fun load(): List<JellyfinAccount>? = try {
        accounts.load()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        _step.value = JellyfinStep.Failed
        null
    }

    private suspend fun askCode(found: JellyfinFound) {
        last = { askCode(found) }
        _step.value = JellyfinStep.Working
        val saved = load() ?: return
        // Signing in again only accepts the source's user, also when its account is gone.
        val account = again?.let { source ->
            saved.firstOrNull { it.key == keyOf(source) }
                ?: JellyfinAccount(source.serverId, source.userId, UUID.randomUUID().toString(), null)
        }
        // The address already saved for this account is one the user accepted.
        val asked = httpAsked || (account != null && found.address == account.addresses.firstOrNull())
        // Before anything is asked: a server signed in to over HTTPS is not signed in to over HTTP by itself.
        if (!asked && !found.address.isHttps &&
            saved.any { it.serverId == found.serverId && it.addresses.firstOrNull()?.isHttps == true }
        ) {
            _step.value = JellyfinStep.HttpsSaved
            return
        }
        when (val start = auth.start(found, deviceName(), account)) {
            is JellyfinSignInStart.Code -> waitFor(start.pending, found, asked, account?.userName.orEmpty())
            JellyfinSignInStart.TooOld -> _step.value = JellyfinStep.TooOld(found.serverName, found.version)
            JellyfinSignInStart.Disabled -> _step.value = JellyfinStep.Disabled(found.serverName)
            JellyfinSignInStart.NotAllowed -> _step.value = JellyfinStep.NotAllowed(found.serverName)
            JellyfinSignInStart.OtherServer -> _step.value = JellyfinStep.OtherServer
            is JellyfinSignInStart.Failed -> _step.value = failure(start.kind, found)
        }
    }

    private fun failure(kind: JellyfinException.Kind?, found: JellyfinFound) =
        if (kind == JellyfinException.Kind.NETWORK) {
            JellyfinStep.Unreachable(found.serverName)
        } else {
            JellyfinStep.Failed
        }

    /** The seconds [code] has left. The screen counts them by itself, whatever the server takes to answer. */
    fun remainingS(code: JellyfinStep.Code): Int = ((code.deadlineMs - clock()) / 1000).toInt().coerceAtLeast(0)

    /** The server is asked every few seconds, until the code runs out. */
    private suspend fun waitFor(
        pending: JellyfinQuickConnect,
        found: JellyfinFound,
        asked: Boolean,
        expectedUser: String,
    ) {
        // A second early, so that asking never finds the code run out, which would make it wait.
        val deadline = clock() + (pending.expiresInS - 1) * 1000L
        var settled = false
        _step.value = JellyfinStep.Code(pending.code, deadline, found.serverName, found.address)
        try {
            while (true) {
                wait(minOf(POLL_MS, deadline - clock()).coerceAtLeast(0))
                awaitVisible()
                if (clock() >= deadline) {
                    _step.value = JellyfinStep.Expired
                    return
                }
                when (val state = auth.poll(pending)) {
                    // The code stays valid: it is asked again until it expires.
                    JellyfinSignInState.Waiting, is JellyfinSignInState.Failed -> continue
                    is JellyfinSignInState.SignedIn -> {
                        settled = true
                        save(state, found, asked) // nothing may come between the answer and this
                    }
                    JellyfinSignInState.Expired -> _step.value = JellyfinStep.Expired
                    JellyfinSignInState.Disabled -> _step.value = JellyfinStep.Disabled(found.serverName)
                    JellyfinSignInState.NotAllowed -> _step.value = JellyfinStep.NotAllowed(found.serverName)
                    is JellyfinSignInState.WrongUser ->
                        _step.value = JellyfinStep.WrongUser(state.userName, expectedUser)
                    JellyfinSignInState.OtherServer -> _step.value = JellyfinStep.OtherServer
                }
                return
            }
        } finally {
            // Also when the screen is left. It does nothing for a code that is spent.
            if (!settled) background.launch { auth.abandon(pending) }
        }
    }

    private suspend fun save(state: JellyfinSignInState.SignedIn, found: JellyfinFound, asked: Boolean) {
        try {
            saver.save(state.account, asked)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The new sign-in has been logged out.
            _step.value = if ((e as? JellyfinException)?.kind == JellyfinException.Kind.NOT_SECURE) {
                JellyfinStep.HttpsSaved
            } else {
                JellyfinStep.SaveFailed
            }
            return
        }
        if (again != null) {
            _step.value = JellyfinStep.Done(again)
        } else {
            signedIn = found to state.account.userId
            listLibraries(found, state.account.userId)
        }
    }

    private suspend fun listLibraries(found: JellyfinFound, userId: String) {
        last = { listLibraries(found, userId) }
        _step.value = JellyfinStep.Working
        val libraries = try {
            val source = JellyfinSource(found.serverId, userId, found.serverName, emptySet())
            jellyfinLibraries(
                server.get(source, listOf("UserViews"), emptyMap()).decoded(JellyfinViews.serializer()).items,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _step.value = failure((e as? JellyfinException)?.kind, found)
            return
        }
        if (libraries.rows.isEmpty()) {
            _step.value = JellyfinStep.NoLibraries(found.serverName)
            return
        }
        // A saved source keeps its choice: adding it again must not widen it for every profile that uses it.
        val all = libraries.rows.mapTo(HashSet()) { it.key }
        val kept = savedSections(found.serverId, userId).orEmpty().filterTo(HashSet()) { it in all }
        _step.value = JellyfinStep.Libraries(
            found.serverName, PlexLibraryChoice(libraries.rows, kept.ifEmpty { all }), libraries.mixed,
        )
    }

    /** Checks or unchecks one library of [JellyfinStep.Libraries]. */
    fun toggle(key: String) {
        val now = _step.value as? JellyfinStep.Libraries ?: return
        _step.value = JellyfinStep.Libraries(now.serverName, now.choice.toggle(key), now.mixed)
    }

    /** Ends the sign-in with the checked libraries; nothing happens while none is checked. */
    fun confirmLibraries() {
        val now = _step.value as? JellyfinStep.Libraries ?: return
        val (found, userId) = signedIn ?: return
        if (!now.choice.canContinue) return
        // If the source cannot be saved the account is given up, and a new code is needed.
        last = { askCode(found) }
        _step.value = JellyfinStep.Done(
            jellyfinSource(found.serverId, userId, found.serverName, now.choice),
        )
    }

    /** The screen was left: an account no source reads is deleted and logged out. */
    suspend fun discard() = saver.discard()

    private companion object {
        const val POLL_MS = 5000L
    }
}
