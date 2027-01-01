package it.homecinema.tv.data.plex

import it.homecinema.tv.source.PlexSource
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The verified connection of each Plex source: the server's address and the token it accepts. One per process.
 *
 * Addresses and server tokens come from plex.tv. When plex.tv cannot be asked, the saved ones are used, and the
 * server still has to prove its identity. Network and server failures are [PlexException]s:
 * [PlexException.Kind.UNAUTHORIZED] means the account has to sign in again. Reading the accounts file can also
 * throw an [java.io.IOException], [NewerPlexAccountsException] included.
 */
class PlexSession(
    private val http: PlexHttp,
    private val auth: PlexAuth,
    private val store: PlexAccountStore,
) {
    private class Link(val connection: PlexConnection, val clientId: String, val token: ServerToken)

    private val links = ConcurrentHashMap<String, Link>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    // Guarded by [links]. A connection made while either changed is neither cached nor saved.
    private var generation = 0
    private var removals = 0

    /** The connection in use for [source], made if there is none. */
    suspend fun connection(source: PlexSource): PlexConnection = link(source).connection

    /**
     * GET from the server of [source]. If the server cannot be reached the connection is chosen again and the
     * request repeated once. After a 401 the server token is read from plex.tv again, once, and the request
     * repeated once. Any other status is returned.
     */
    suspend fun get(
        source: PlexSource,
        path: List<String>,
        query: Map<String, String> = emptyMap(),
        page: PlexPage? = null,
    ): PlexResponse = request(source, { it.code }, {}, { it }) { link ->
        http.server(link.connection, path, link.clientId, query, page)
    }

    /** As [PlexHttp.command], with the same retries as [get]. */
    suspend fun command(
        source: PlexSource,
        method: PlexMethod,
        path: List<String>,
        query: Map<String, String>,
        sessionId: String? = null,
    ): PlexResponse = request(source, { it.code }, {}, { it }) { link ->
        http.command(link.connection, method, path, link.clientId, query, sessionId)
    }

    /**
     * As [command], tried once, for what is worth less than the playback going on: a failure or a refusal leaves
     * the connection that playback is using as it is.
     */
    suspend fun commandOnce(
        source: PlexSource,
        method: PlexMethod,
        path: List<String>,
        query: Map<String, String>,
        sessionId: String? = null,
    ): PlexResponse = link(source).let { link ->
        http.command(link.connection, method, path, link.clientId, query, sessionId)
    }

    /** The GET twin of [commandOnce]: one attempt, no renewal, the connection is never dropped. */
    suspend fun getOnce(
        source: PlexSource,
        path: List<String>,
        query: Map<String, String> = emptyMap(),
        page: PlexPage? = null,
    ): PlexResponse = link(source).let { link ->
        http.server(link.connection, path, link.clientId, query, page)
    }

    /**
     * Part of a file of the server, as [PlexHttp.stream], with the same retries as [get]. If the token is refused
     * and no other can be had for lack of network it is [PlexException.Kind.RENEWAL_FAILED]: the server is there.
     */
    suspend fun stream(source: PlexSource, partKey: String, position: Long, length: Long): PlexStream =
        request(
            source,
            { it.code },
            { it.close() },
            { if (it.kind == PlexException.Kind.NETWORK) PlexException(PlexException.Kind.RENEWAL_FAILED, 401) else it },
        ) { link ->
            http.stream(link.connection, partKey, link.clientId, position, length)
        }

    /** Forgets the connection of [source]: the next request chooses it again. */
    fun drop(source: PlexSource) {
        links.remove(source.id)
    }

    private suspend fun <T> request(
        source: PlexSource,
        code: (T) -> Int,
        discard: (T) -> Unit,
        renewalFailure: (PlexException) -> PlexException,
        ask: suspend (Link) -> T,
    ): T {
        var link = link(source)
        val response = try {
            send(source, link, ask)
        } catch (e: PlexException) {
            if (e.kind != PlexException.Kind.NETWORK) throw e
            link = link(source) // the server may have another address by now
            send(source, link, ask)
        }
        if (code(response) != 401) return response
        discard(response)
        val renewed = try {
            renew(source, link)
        } catch (e: PlexException) {
            throw renewalFailure(e)
        }
        val again = send(source, renewed, ask)
        if (code(again) != 401) return again
        discard(again)
        links.remove(source.id, renewed)
        throw PlexException(PlexException.Kind.UNAUTHORIZED, 401)
    }

    /** Drops every connection. A change of the stored accounts goes through [forgetting] instead. */
    fun forget() = synchronized(links) {
        generation++
        links.clear()
    }

    /**
     * Runs [change] of the stored accounts: a sign-in being saved, or a removal. Connections are dropped before and
     * after it, even if it fails, and none made meanwhile is cached or saved: it may hold the old account.
     */
    suspend fun <T> forgetting(change: suspend () -> T): T {
        synchronized(links) {
            removals++
            forget()
        }
        try {
            return change()
        } finally {
            synchronized(links) {
                forget()
                removals--
            }
        }
    }

    private fun unchangedSince(started: Int) = synchronized(links) { removals == 0 && generation == started }

    private suspend fun <T> send(source: PlexSource, link: Link, ask: suspend (Link) -> T): T = try {
        ask(link)
    } catch (e: PlexException) {
        if (e.kind == PlexException.Kind.NETWORK) links.remove(source.id, link)
        throw e
    }

    private fun lock(source: PlexSource) = locks.getOrPut(source.id) { Mutex() }

    private suspend fun link(source: PlexSource): Link = links[source.id] ?: lock(source).withLock {
        links[source.id] ?: openAndKeep(source, useSaved = true)
    }

    /** Replaces [refused], unless another caller already has, with another token. */
    private suspend fun renew(source: PlexSource, refused: Link): Link = lock(source).withLock {
        links[source.id]?.takeIf { it.token != refused.token } ?: run {
            links.remove(source.id)
            // The saved token is the refused one: only plex.tv can help.
            openAndKeep(source, useSaved = false)
        }
    }

    private suspend fun openAndKeep(source: PlexSource, useSaved: Boolean): Link {
        val started = synchronized(links) { generation }
        val link = open(source, useSaved, started)
        synchronized(links) { if (unchangedSince(started)) links[source.id] = link }
        return link
    }

    private suspend fun open(source: PlexSource, useSaved: Boolean, started: Int): Link {
        val account = store.load().firstOrNull { it.accountId == source.accountId }
        val token = account?.token ?: throw PlexException(PlexException.Kind.UNAUTHORIZED)
        val saved = account.servers.firstOrNull { it.machineId == source.machineId }

        val listed = try {
            auth.servers(token, account.clientId).firstOrNull { it.machineId == source.machineId }
                ?: throw PlexException(PlexException.Kind.NO_SERVER)
        } catch (e: PlexException) {
            val final = e.kind == PlexException.Kind.UNAUTHORIZED || e.kind == PlexException.Kind.NO_SERVER
            if (final || !useSaved) throw e
            val savedToken = saved?.token ?: throw e
            val address = saved.address ?: throw e
            val server = PlexServer(source.machineId, source.serverName, savedToken, listOf(address))
            val found = http.connect(server, account.clientId) ?: throw PlexException(PlexException.Kind.NETWORK)
            return Link(found, account.clientId, savedToken)
        }

        val connection = http.connect(listed, account.clientId)
        // The new token is kept even if no address answers now.
        val address = connection?.address
        if (saved?.token != listed.token || (address != null && saved.address != address)) {
            save(account, SavedServer(source.machineId, listed.token, address), started)
        }
        return Link(connection ?: throw PlexException(PlexException.Kind.NETWORK), account.clientId, listed.token)
    }

    private suspend fun save(account: PlexAccount, server: SavedServer, started: Int) {
        try {
            store.updateServer(account.accountId, account.clientId, server) { unchangedSince(started) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The connection works without it; it is read from plex.tv again next time.
        }
    }

    override fun toString() = "PlexSession"
}
