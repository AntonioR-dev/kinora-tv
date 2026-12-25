package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.plex.AccountToken
import it.homecinema.tv.data.plex.PinState
import it.homecinema.tv.data.plex.PlexAccount
import it.homecinema.tv.data.plex.PlexAccountStore
import it.homecinema.tv.data.plex.PlexAuth
import it.homecinema.tv.data.plex.PlexConnection
import it.homecinema.tv.data.plex.PlexException
import it.homecinema.tv.data.plex.PlexHttp
import it.homecinema.tv.data.plex.PlexPin
import it.homecinema.tv.data.plex.PlexServer
import it.homecinema.tv.data.plex.PlexSession
import it.homecinema.tv.data.plex.SavedServer
import it.homecinema.tv.data.plex.container
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.SourceRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/*
 * Signing in to Plex and picking a server (tested on the JVM). Nothing is saved until [PlexSignInSaver]; leaving
 * the screen cancels the coroutine and drops what was read. No state here may put a token, code, host, account or
 * server name in a `toString()`.
 */

/** A server as the choice lists it. */
class PlexServerRow(val machineId: String, val name: String, val owned: Boolean, val reachable: Boolean) {
    override fun toString() = "PlexServerRow"
}

/** What was signed in and picked, not saved yet. */
class PlexSignedIn(
    val accountId: String,
    val clientId: String,
    val token: AccountToken,
    /** The server of [source], with the token it accepts and, if it answered, its address. */
    val server: SavedServer,
    /** Every server plex.tv listed, to renew the tokens of the ones already saved. */
    val listed: List<SavedServer>,
    val source: PlexSource,
) {
    override fun toString() = "PlexSignedIn"
}

sealed interface PlexStep {
    /** The explanation before anything is asked of Plex. */
    data object Start : PlexStep
    data object Working : PlexStep

    class Code(val code: String, val remainingS: Int) : PlexStep {
        override fun toString() = "Code"
    }

    data object Expired : PlexStep

    /** plex.tv could not be reached. */
    data object Offline : PlexStep

    /** plex.tv or the server answered something that cannot be used. */
    data object Failed : PlexStep

    class Servers(val rows: List<PlexServerRow>) : PlexStep {
        override fun toString() = "Servers"
    }

    data object NoServer : PlexStep

    class Unreachable(val serverName: String) : PlexStep {
        override fun toString() = "Unreachable"
    }

    /** The libraries of the picked server: all checked at first, or those of the source already saved. */
    class Libraries(val serverName: String, val choice: PlexLibraryChoice) : PlexStep {
        override fun toString() = "Libraries"
    }

    class NoLibraries(val serverName: String) : PlexStep {
        override fun toString() = "NoLibraries"
    }

    /** Signing in again, with an account that is not the source's. */
    data object OtherAccount : PlexStep

    class Done(val result: PlexSignedIn) : PlexStep {
        override fun toString() = "Done"
    }
}

/**
 * [again]: the source to sign in again to; null to add one. [clock] must be the one of [auth]. [awaitVisible]
 * returns once the screen is in sight: plex.tv is not asked while it is not. [savedSections]: the libraries of the
 * source already saved for that server and account, null if there is none.
 */
class PlexSignInFlow(
    private val http: PlexHttp,
    private val auth: PlexAuth,
    private val again: PlexSource? = null,
    private val savedSections: (machineId: String, accountId: String) -> Set<String>? = { _, _ -> null },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val awaitVisible: suspend () -> Unit = {},
    private val wait: suspend (ms: Long) -> Unit = { delay(it) },
) {
    private class Claim(val token: AccountToken, val clientId: String)
    private class Found(val server: PlexServer, val connection: PlexConnection?)

    private val _step = MutableStateFlow<PlexStep>(PlexStep.Start)
    val step: StateFlow<PlexStep> = _step.asStateFlow()

    /** Kept after a failure, so that a code already typed is not asked for again. */
    private var claim: Claim? = null
    private var accountId = ""
    private var found: List<Found> = emptyList()

    /** From the explanation, or again after a failure. */
    suspend fun run() {
        _step.value = PlexStep.Working
        try {
            val signed = claim ?: askForCode() ?: return
            claim = signed
            listServers(signed)
        } catch (e: PlexException) {
            fail(e)
        }
    }

    /** The server picked, with its address, while its libraries are chosen. */
    private var picked: Pair<String, SavedServer>? = null

    /** One of the reachable servers of [PlexStep.Servers]: its libraries are then chosen. */
    suspend fun pick(machineId: String) {
        val signed = claim ?: return
        val picked = found.firstOrNull { it.server.machineId == machineId } ?: return
        val connection = picked.connection ?: return
        _step.value = PlexStep.Working
        val sections = try {
            http.server(connection, listOf("library", "sections"), signed.clientId).container().directories.orEmpty()
        } catch (e: PlexException) {
            if (e.kind == PlexException.Kind.NETWORK) {
                _step.value = PlexStep.Unreachable(picked.server.name)
            } else {
                _step.value = PlexStep.Failed
            }
            return
        }
        val libraries = plexLibraries(sections)
        if (libraries.isEmpty()) {
            _step.value = PlexStep.NoLibraries(picked.server.name)
            return
        }
        this.picked = picked.server.name to SavedServer(machineId, picked.server.token, connection.address)
        // A saved source keeps its choice: adding it again must not widen it for every profile that uses it.
        val all = libraries.mapTo(HashSet()) { it.key }
        val kept = savedSections(machineId, accountId).orEmpty().filterTo(HashSet()) { it in all }
        _step.value = PlexStep.Libraries(
            picked.server.name, PlexLibraryChoice(libraries, kept.ifEmpty { all }),
        )
    }

    /** Checks or unchecks one library of [PlexStep.Libraries]. */
    fun toggle(key: String) {
        val now = _step.value as? PlexStep.Libraries ?: return
        _step.value = PlexStep.Libraries(now.serverName, now.choice.toggle(key))
    }

    /** Ends the sign-in with the checked libraries; nothing happens while none is checked. */
    fun confirmLibraries() {
        val now = _step.value as? PlexStep.Libraries ?: return
        val signed = claim ?: return
        val (serverName, server) = picked ?: return
        if (!now.choice.canContinue) return
        done(signed, server, now.choice.source(server.machineId, accountId, serverName))
    }

    /** The claimed token, or null once the code has expired. */
    private suspend fun askForCode(): Claim? {
        val pin: PlexPin = auth.createPin()
        var pauseMs = 0L
        while (true) {
            val leftMs = pin.deadlineMs - clock()
            _step.value = PlexStep.Code(pin.code, (leftMs.coerceAtLeast(0) / 1000).toInt())
            // One step per second, so that the time left keeps moving through a longer pause.
            wait(POLL_MS)
            awaitVisible()
            pauseMs -= POLL_MS
            if (pauseMs > 0 && clock() < pin.deadlineMs) continue
            when (val state = auth.poll(pin)) {
                is PinState.Claimed -> {
                    _step.value = PlexStep.Working
                    return Claim(state.token, pin.clientId)
                }
                PinState.Expired -> {
                    _step.value = PlexStep.Expired
                    return null
                }
                is PinState.RateLimited -> pauseMs = (state.retryAfterS ?: RATE_PAUSE_S) * 1000L
                // The code stays valid: it is asked again until it expires.
                PinState.Waiting, PinState.NetworkError -> Unit
            }
        }
    }

    private suspend fun listServers(signed: Claim) {
        accountId = auth.accountId(signed.token, signed.clientId)
        if (again != null && accountId != again.accountId) {
            claim = null
            _step.value = PlexStep.OtherAccount
            return
        }
        val servers = auth.servers(signed.token, signed.clientId)
        val wanted = if (again == null) servers else servers.filter { it.machineId == again.machineId }
        if (wanted.isEmpty()) {
            _step.value = PlexStep.NoServer
            return
        }
        found = coroutineScope {
            wanted.map { async { Found(it, http.connect(it, signed.clientId)) } }.awaitAll()
        }
        if (again != null) {
            // A server that is off can be signed in to all the same: its new token is what is needed.
            val own = found.first()
            done(signed, SavedServer(again.machineId, own.server.token, own.connection?.address), again, servers)
        } else if (found.none { it.connection != null }) {
            val named = wanted.firstOrNull { it.owned } ?: wanted.first()
            _step.value = PlexStep.Unreachable(named.name)
        } else {
            _step.value = PlexStep.Servers(
                found.sortedBy { it.connection == null }.map {
                    PlexServerRow(it.server.machineId, it.server.name, it.server.owned, it.connection != null)
                },
            )
        }
    }

    private fun done(
        signed: Claim,
        server: SavedServer,
        source: PlexSource,
        listed: List<PlexServer> = found.map { it.server },
    ) {
        _step.value = PlexStep.Done(
            PlexSignedIn(
                accountId, signed.clientId, signed.token, server,
                listed.map { SavedServer(it.machineId, it.token, null) }, source,
            ),
        )
    }

    private fun fail(error: PlexException) {
        if (error.kind == PlexException.Kind.UNAUTHORIZED) claim = null
        _step.value = if (error.kind == PlexException.Kind.NETWORK) PlexStep.Offline else PlexStep.Failed
    }

    private companion object {
        const val POLL_MS = 1000L
        const val RATE_PAUSE_S = 5
    }
}

/** Saves a finished sign-in. Both calls run whole even if the caller is cancelled. */
class PlexSignInSaver(
    private val store: PlexAccountStore,
    private val session: PlexSession,
    private val sources: SourceRepository,
) {
    /** The account, and its source chosen for the profile in use. Throws, leaving nothing new behind. */
    suspend fun add(signed: PlexSignedIn): Unit = withContext(NonCancellable) {
        val before = store.load().firstOrNull { it.accountId == signed.accountId }
        val known = before != null
        // The registry may not list the sources (unreadable, or newer): a server already kept is never dropped.
        val hadServer = before?.servers.orEmpty().any { it.machineId == signed.source.machineId }
        save(signed)
        try {
            sources.choosePlex(signed.source)
        } catch (e: Exception) {
            // Nothing is left of a server no source reads, nor of an account that was not there before.
            val used = sources.saved.value.mapNotNull { it.plex }.filter { it.accountId == signed.accountId }
            val machineId = signed.source.machineId
            if (!hadServer && used.none { it.machineId == machineId }) {
                runCatching {
                    session.forgetting {
                        if (!known && used.isEmpty()) {
                            store.remove(signed.accountId)
                        } else {
                            store.removeServer(signed.accountId, machineId)
                        }
                    }
                }
            }
            throw e
        }
        Unit
    }

    /** Signing in again: only the account changes, no source and no choice. */
    suspend fun renew(signed: PlexSignedIn): Unit = withContext(NonCancellable) { save(signed) }

    /** The stored account is replaced whole, so the servers it already had are carried over. */
    private suspend fun save(signed: PlexSignedIn) {
        val before = store.load().firstOrNull { it.accountId == signed.accountId }?.servers.orEmpty()
        val ids = (before.map { it.machineId } + signed.server.machineId).distinct()
        val servers = ids.map { id ->
            val old = before.firstOrNull { it.machineId == id }
            val new = if (id == signed.server.machineId) {
                signed.server
            } else {
                signed.listed.firstOrNull { it.machineId == id }
            }
            SavedServer(id, new?.token ?: old?.token, new?.address ?: old?.address)
        }
        session.forgetting {
            store.save(PlexAccount(signed.accountId, signed.clientId, signed.token, servers))
        }
    }
}
