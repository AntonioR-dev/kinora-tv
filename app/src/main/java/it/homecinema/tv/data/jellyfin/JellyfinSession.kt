package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.RangeStream
import it.homecinema.tv.source.JellyfinSource
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A new address of a source's server, found without a token and not saved: the user is shown [found] and, if they
 * accept it, [JellyfinSession.confirm] saves it. Only [JellyfinSession.findAddress] makes one.
 */
class JellyfinMove internal constructor(
    val found: JellyfinFound,
    internal val key: JellyfinAccountKey,
    internal val deviceId: String,
    internal val from: JellyfinAddress,
) {
    override fun toString() = "JellyfinMove"
}

/**
 * The verified connection of each Jellyfin source: the saved address, whose server has given the expected id, and
 * the saved token. One per process. The token never goes to an address the user has not accepted.
 *
 * Failures are [JellyfinException]s. Reading the accounts file can also throw an [java.io.IOException],
 * [NewerJellyfinAccountsException] included.
 */
class JellyfinSession(
    private val http: JellyfinHttp,
    private val auth: JellyfinAuth,
    private val store: JellyfinAccountStore,
    private val deviceName: () -> String,
) {
    private class Link(
        val connection: JellyfinConnection,
        val device: JellyfinDevice,
        val token: JellyfinToken,
    )

    private val links = ConcurrentHashMap<String, Link>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Held while the stored accounts change. */
    private val changes = Mutex()

    // Guarded by [links]. A connection made while either changed is not cached.
    private var generation = 0
    private var changing = false

    /**
     * A request to the server of [source]. A GET that does not get through is made once more, on a connection
     * checked anew. A 401 is confirmed with `/Users/Me` before it is believed, see [refused]. Any other status is
     * returned as it is, 403 included: it says nothing about the sign-in.
     */
    suspend fun request(
        source: JellyfinSource,
        path: List<String>,
        query: Map<String, String> = emptyMap(),
        method: JellyfinMethod = JellyfinMethod.GET,
        json: String? = null,
        brief: Boolean = false,
        // A write that may have arrived is repeated only if the caller says it can be.
        repeatable: Boolean = method == JellyfinMethod.GET,
    ): JellyfinResponse = exchange(
        source,
        repeatable = repeatable,
        code = { it.code },
        discard = {},
        refusedAs = { it },
    ) { link ->
        http.server(link.connection, link.device, path, query, method, json, brief)
    }

    /**
     * As a brief [request], tried once, for what is worth less than the playback going on: a failure or a refusal
     * leaves the connection that playback is using as it is, and any status is returned.
     */
    suspend fun requestOnce(
        source: JellyfinSource,
        path: List<String>,
        method: JellyfinMethod,
        json: String?,
        query: Map<String, String> = emptyMap(),
    ): JellyfinResponse = link(source).let { link ->
        http.server(link.connection, link.device, path, query, method, json, brief = true)
    }

    /**
     * A range of the file of the item [itemId] of [source], as [JellyfinHttp.stream], by the same rules as
     * [request]. The caller closes it. If a 401 turns out to be something else, which `/Users/Me` says with its
     * status, that is thrown as a [JellyfinAnswerException].
     */
    suspend fun stream(source: JellyfinSource, itemId: String, position: Long, length: Long): RangeStream = exchange(
        source,
        repeatable = true,
        code = { it.code },
        discard = { it.close() },
        refusedAs = { throw JellyfinAnswerException(it.code) },
    ) { link ->
        http.stream(link.connection, link.device, itemId, position, length)
    }

    private suspend fun <T> exchange(
        source: JellyfinSource,
        repeatable: Boolean,
        code: (T) -> Int,
        discard: (T) -> Unit,
        refusedAs: (JellyfinResponse) -> T,
        ask: suspend (Link) -> T,
    ): T {
        var link = link(source)
        var response = try {
            send(source, link) { ask(link) }
        } catch (e: JellyfinException) {
            if (e.kind != JellyfinException.Kind.NETWORK || !repeatable) throw e
            link = link(source)
            send(source, link) { ask(link) }
        }
        if (code(response) != 401) return response
        discard(response)
        // Signing in again on the same device ends the old token: a request made with it says nothing.
        if (account(source)?.token != link.token) {
            links.remove(source.id, link)
            link = link(source)
            response = send(source, link) { ask(link) }
            if (code(response) != 401) return response
            discard(response)
        }
        return refusedAs(refused(source, link))
    }

    /**
     * The server of [source], asked without a token at its saved address, if its version is too old; null if it is
     * not, or without a saved sign-in and address: then signing in again comes first, and checks the version. Nothing
     * saved is changed.
     */
    suspend fun outdatedServer(source: JellyfinSource): JellyfinFound? {
        val address = account(source)?.takeIf { it.token != null }?.addresses?.firstOrNull() ?: return null
        return http.find(listOf(address), source.serverId).takeUnless { JellyfinAuth.isSupported(it.version) }
    }

    /** Forgets the connection of [source]: the next request checks the server again. */
    fun drop(source: JellyfinSource) {
        links.remove(source.id)
    }

    /**
     * Runs [change] of the stored accounts, one at a time. Connections are dropped before and after it, even if it
     * fails, and none made meanwhile is cached: it may hold the old account.
     */
    suspend fun <T> forgetting(change: suspend () -> T): T = changes.withLock {
        synchronized(links) {
            changing = true
            forget()
        }
        try {
            change()
        } finally {
            synchronized(links) {
                forget()
                changing = false
            }
        }
    }

    /**
     * Saves what [JellyfinAuth.poll] returned as signed in, and logs out the sign-in it replaces; if it cannot be
     * saved, the new one is logged out and the failure thrown. To be called with no suspension point after the
     * poll: from here on it completes even if the caller is cancelled.
     */
    suspend fun save(account: JellyfinAccount): Unit = withContext(NonCancellable) {
        val replaced = try {
            forgetting { store.save(account) }
        } catch (e: Exception) {
            auth.logout(account, deviceName())
            throw e
        }
        if (replaced != null) auth.logout(replaced, deviceName())
    }

    /** Ends the sign-in of [account] on its server, as [JellyfinAuth.logout]. */
    suspend fun logout(account: JellyfinAccount): Boolean = auth.logout(account, deviceName())

    /**
     * Looks for the server of [source] at what the user typed. No token is sent. A source saved over HTTPS is
     * looked for over HTTP only if the text says `http://`. [onRefused] as in [JellyfinHttp.find].
     */
    suspend fun findAddress(
        source: JellyfinSource,
        typed: String,
        onRefused: (JellyfinAddress) -> Unit = {},
    ): JellyfinMove = find(
        source,
        JellyfinAddress.typed(typed),
        httpAsked = typed.trim().startsWith("http://", ignoreCase = true),
        onRefused,
    )

    /** As [findAddress], for addresses found by a search: after HTTPS, HTTP is never offered. */
    suspend fun findAddress(source: JellyfinSource, candidates: List<JellyfinAddress>): JellyfinMove =
        find(source, candidates, httpAsked = false)

    /**
     * The user accepted [move]: it becomes the source's address. False, with nothing changed, if the sign-in or
     * its address changed since it was found.
     */
    suspend fun confirm(move: JellyfinMove): Boolean =
        forgetting { store.moveAddress(move.key, move.deviceId, move.from, move.found.address) }

    private suspend fun find(
        source: JellyfinSource,
        candidates: List<JellyfinAddress>,
        httpAsked: Boolean,
        onRefused: (JellyfinAddress) -> Unit = {},
    ): JellyfinMove {
        val account = account(source)
        val from = account?.addresses?.firstOrNull() ?: throw JellyfinException(JellyfinException.Kind.SIGN_IN)
        val allowed = candidates.filter { it.isHttps || !from.isHttps || httpAsked }
        if (allowed.isEmpty() && candidates.isNotEmpty()) {
            throw JellyfinException(JellyfinException.Kind.NOT_SECURE)
        }
        return JellyfinMove(http.find(allowed, source.serverId, onRefused), account.key, account.deviceId, from)
    }

    /**
     * Why [link] got a 401. The id is asked again first, without a token: another server at the address is not an
     * expired sign-in. Then `/Users/Me`, once: refused too, the user has to sign in again; answered, what was asked
     * for is no longer open to them. Anything else it says is returned as it is.
     */
    private suspend fun refused(source: JellyfinSource, link: Link): JellyfinResponse {
        val connection = send(source, link) {
            http.connect(link.connection.address, source.serverId, link.token.value)
        } ?: run {
            links.remove(source.id, link)
            throw JellyfinException(JellyfinException.Kind.OTHER_SERVER)
        }
        val me = send(source, link) { http.server(connection, link.device, listOf("Users", "Me"), brief = true) }
        return when (me.code) {
            401 -> {
                links.remove(source.id, link)
                throw JellyfinException(JellyfinException.Kind.SIGN_IN)
            }
            in 200..299 -> throw JellyfinException(JellyfinException.Kind.NOT_AVAILABLE)
            else -> me
        }
    }

    private suspend fun <T> send(source: JellyfinSource, link: Link, ask: suspend () -> T): T = try {
        ask()
    } catch (e: CancellationException) {
        throw e
    } catch (e: JellyfinException) {
        links.remove(source.id, link)
        throw e
    }

    private fun forget() {
        generation++
        links.clear()
    }

    private suspend fun account(source: JellyfinSource): JellyfinAccount? {
        val key = JellyfinAccountKey(source.serverId, source.userId)
        return store.load().firstOrNull { it.key == key }
    }

    private suspend fun link(source: JellyfinSource): Link =
        links[source.id] ?: locks.getOrPut(source.id) { Mutex() }.withLock {
            links[source.id] ?: open(source)
        }

    private suspend fun open(source: JellyfinSource): Link {
        val started = synchronized(links) { generation }
        val account = account(source)
        val token = account?.token
        val address = account?.addresses?.firstOrNull()
        if (token == null || address == null) throw JellyfinException(JellyfinException.Kind.SIGN_IN)
        val connection = http.connect(address, source.serverId, token.value)
            ?: throw JellyfinException(JellyfinException.Kind.OTHER_SERVER)
        val link = Link(connection, JellyfinDevice(deviceName(), account.deviceId), token)
        synchronized(links) { if (!changing && generation == started) links[source.id] = link }
        return link
    }

    override fun toString() = "JellyfinSession"
}
