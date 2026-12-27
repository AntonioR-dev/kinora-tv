package it.homecinema.tv.source

import it.homecinema.tv.data.jellyfin.JellyfinAccount
import it.homecinema.tv.data.jellyfin.JellyfinAccountKey
import it.homecinema.tv.data.jellyfin.JellyfinAccountStore
import it.homecinema.tv.data.jellyfin.JellyfinException
import it.homecinema.tv.data.jellyfin.JellyfinSession
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

private val PAIR = ListSerializer(String.serializer())

/** A server and one of its users as the one string [ServerAccounts] takes; it cannot be read two ways. */
fun jellyfinAccountId(serverId: String, userId: String): String = Json.encodeToString(PAIR, listOf(serverId, userId))

private fun keyOf(accountId: String): JellyfinAccountKey {
    val (serverId, userId) = Json.decodeFromString(PAIR, accountId)
    return JellyfinAccountKey(serverId, userId)
}

/**
 * Deletes the Jellyfin accounts no source reads with, and logs their tokens out. The deletion is done when a call
 * returns; the server is told afterwards, in [scope], since the registry waits for these calls and a server that
 * is off takes long to give up. A logout that fails changes nothing here: see [serverTold].
 */
class JellyfinAccountCleaner(
    private val store: JellyfinAccountStore,
    /** Asked for only when there is something to delete: the cleaner is made at app start, the session is not. */
    private val session: () -> JellyfinSession,
    private val logout: suspend (JellyfinAccount) -> Boolean,
    private val scope: CoroutineScope,
) : ServerAccounts {
    private val told = ConcurrentHashMap<JellyfinAccountKey, Deferred<Boolean>>()

    override suspend fun retain(accountIds: Set<String>) {
        // Run at every start: without a file there is no account, and nothing else is built.
        if (!store.hasFile()) return
        val keys = accountIds.mapTo(HashSet(), ::keyOf)
        session().forgetting { store.retain(keys) }.forEach(::logOut)
    }

    override suspend fun remove(accountId: String) {
        val key = keyOf(accountId)
        session().forgetting { store.remove(key) }?.let(::logOut)
    }

    /** An account is of one server: there is nothing of a server to delete while the account stays. */
    override suspend fun removeServer(accountId: String, serverId: String) = Unit

    /**
     * Whether the server of a removed account no longer accepts its token; waits for the answer. Null if nothing
     * was removed for [key] in this process.
     */
    suspend fun serverTold(key: JellyfinAccountKey): Boolean? = told[key]?.await()

    private fun logOut(account: JellyfinAccount) {
        told[account.key] = scope.async { logout(account) }
    }
}

/**
 * Keeps a sign-in and gives its source to the profile in use. The account is saved first, since the libraries are
 * listed with it, so whoever gives the sign-in up after [save] calls [discard]. One for each sign-in.
 */
class JellyfinSignInSaver(
    private val store: JellyfinAccountStore,
    private val session: JellyfinSession,
    private val cleaner: JellyfinAccountCleaner,
    private val sources: SourceRepository,
) {
    /** The account saved by [save], if it was not there before. */
    @Volatile private var added: JellyfinAccountKey? = null

    /**
     * As [JellyfinSession.save], with the same contract: no suspension point between the poll and this call.
     *
     * An account saved over HTTPS is not moved to HTTP unless the user typed `http://` ([httpAsked]): the new
     * sign-in is logged out and [JellyfinException.Kind.NOT_SECURE] thrown.
     */
    suspend fun save(account: JellyfinAccount, httpAsked: Boolean = false): Unit = withContext(NonCancellable) {
        val saved = runCatching { store.load() }.getOrNull()
        val old = saved?.firstOrNull { it.key == account.key }
        // Accounts that cannot be read may hold an HTTPS one.
        if (!httpAsked && account.addresses.firstOrNull()?.isHttps == false &&
            (saved == null || old?.addresses?.firstOrNull()?.isHttps == true)
        ) {
            session.logout(account)
            throw JellyfinException(JellyfinException.Kind.NOT_SECURE)
        }
        // Unreadable counts as there: an account in use must never be discarded.
        val existed = saved == null || old != null
        session.save(account)
        if (!existed) added = account.key
    }

    /** Throws if [source] cannot be chosen, after [discard]. */
    suspend fun choose(source: JellyfinSource): LibrarySource = withContext(NonCancellable) {
        try {
            sources.chooseJellyfin(source)
        } catch (e: Exception) {
            runCatching { discard() }
            throw e
        }
    }

    /**
     * Deletes and logs out the account [save] added. One that was already there stays, as does one a saved source
     * reads with.
     */
    suspend fun discard(): Unit = withContext(NonCancellable) {
        val key = added ?: return@withContext
        val used = sources.saved.value.mapNotNull { it.jellyfin }
            .any { it.serverId == key.serverId && it.userId == key.userId }
        if (!used) cleaner.remove(jellyfinAccountId(key.serverId, key.userId))
    }
}
