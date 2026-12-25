package it.homecinema.tv.data.plex

import it.homecinema.tv.data.SecretBox
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A signed-in account. A null [token] could not be decrypted: the account has to sign in again. */
class PlexAccount(
    val accountId: String,
    /** The identifier the token was obtained with. */
    val clientId: String,
    val token: AccountToken?,
    val servers: List<SavedServer> = emptyList(),
) {
    override fun toString() = "PlexAccount"
}

/** What is kept of a server: its token and the last address that worked. */
class SavedServer(val machineId: String, val token: ServerToken?, val address: HttpUrl?) {
    override fun toString() = "SavedServer"
}

/** The file was written by a later version of the app: it is left as it is. */
class NewerPlexAccountsException : IOException("accounts of a newer version")

/**
 * The accounts in `filesDir/plex/accounts.json`. Tokens and addresses are encrypted with [box]. Writes are
 * atomic. A file of a newer version is not touched; one that cannot be understood is deleted, leaving an empty
 * `<file>.bad`, so that no token stays where nothing could remove it. Use one instance per process.
 */
class PlexAccountStore(private val file: File, private val box: SecretBox) {
    private val mutex = Mutex()
    private val tmpFile get() = File(file.path + ".tmp")
    private val badFile get() = File(file.path + ".bad")

    suspend fun load(): List<PlexAccount> = locked {
        read().accounts.map { a ->
            PlexAccount(
                accountId = a.accountId,
                clientId = a.clientId,
                token = open(a.token)?.let(::AccountToken),
                servers = a.servers.map { s ->
                    SavedServer(
                        s.machineId,
                        open(s.token)?.let(::ServerToken),
                        open(s.address)?.toHttpUrlOrNull()?.takeIf { it.isPlexDirect() },
                    )
                },
            )
        }
    }

    /**
     * For a sign-in only: adds the account, or replaces the one with the same id, servers included. A null token
     * or address keeps what was saved for the same client identifier. Later changes go through [updateServer]:
     * an account loaded earlier may be out of date.
     */
    suspend fun save(account: PlexAccount) = locked {
        val saved = read()
        val old = saved.accounts.firstOrNull { it.accountId == account.accountId && it.clientId == account.clientId }
        val entry = AccountDto(
            accountId = account.accountId,
            clientId = account.clientId,
            token = account.token?.let { box.encrypt(it.value) } ?: old?.token,
            servers = account.servers.map { s -> seal(s, old?.servers?.firstOrNull { it.machineId == s.machineId }) },
        )
        val others = saved.accounts.filter { it.accountId != account.accountId }
        write(AccountsDto(accounts = others + entry))
    }

    /**
     * Adds or updates one server of a saved account, reading and writing in one step. A null token or address
     * keeps the saved one. Does nothing if the account is gone or has signed in again with another [clientId], or
     * if [stillValid], asked while no one else can write, says no.
     */
    suspend fun updateServer(
        accountId: String,
        clientId: String,
        server: SavedServer,
        stillValid: () -> Boolean = { true },
    ) = locked {
        if (!stillValid()) return@locked
        val saved = read()
        val index = saved.accounts.indexOfFirst { it.accountId == accountId && it.clientId == clientId }
        if (index < 0) return@locked
        val account = saved.accounts[index]
        val entry = seal(server, account.servers.firstOrNull { it.machineId == server.machineId })
        val servers = account.servers.filter { it.machineId != server.machineId } + entry
        val accounts = saved.accounts.toMutableList()
        accounts[index] = AccountDto(account.accountId, account.clientId, account.token, servers)
        write(AccountsDto(accounts = accounts))
    }

    private fun seal(server: SavedServer, before: ServerDto?) = ServerDto(
        machineId = server.machineId,
        token = server.token?.let { box.encrypt(it.value) } ?: before?.token,
        address = server.address?.let { box.encrypt(it.toString()) } ?: before?.address,
    )

    suspend fun remove(accountId: String) = locked {
        val saved = read()
        val left = saved.accounts.filter { it.accountId != accountId }
        if (left.size != saved.accounts.size) write(AccountsDto(accounts = left))
    }

    /** Deletes the accounts not in [accountIds]. Nothing is decrypted, and nothing written if all are kept. */
    suspend fun retain(accountIds: Set<String>) = locked {
        val saved = read()
        val kept = saved.accounts.filter { it.accountId in accountIds }
        if (kept.size != saved.accounts.size) write(AccountsDto(accounts = kept))
    }

    /** Deletes what is kept of one server; the account stays. */
    suspend fun removeServer(accountId: String, machineId: String) = locked {
        val saved = read()
        var changed = false
        val accounts = saved.accounts.map { a ->
            val servers = a.servers.filter { a.accountId != accountId || it.machineId != machineId }
            if (servers.size == a.servers.size) {
                a
            } else {
                changed = true
                AccountDto(a.accountId, a.clientId, a.token, servers)
            }
        }
        if (changed) write(AccountsDto(accounts = accounts))
    }

    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(Dispatchers.IO) { block() } }

    private fun open(stored: String?): String? =
        // Keystore, Base64 and format failures are of many types; none may lose the other accounts.
        stored?.let { runCatching { box.decrypt(it) }.getOrNull() }

    /** A failure to read the file is thrown: it may be good. */
    private fun read(): AccountsDto {
        if (!file.exists()) return AccountsDto()
        val text = file.readText(StandardCharsets.UTF_8)
        // SerializationException is an IllegalArgumentException; its message quotes the file, so it is dropped.
        val tree = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        val version = (tree?.get("version") as? JsonPrimitive)?.content?.toLongOrNull()
        if (version != null && version > VERSION) throw NewerPlexAccountsException()
        val accounts = tree?.takeIf { version == VERSION }?.let {
            try {
                json.decodeFromJsonElement(AccountsDto.serializer(), it)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        if (accounts != null) return accounts
        badFile.writeText("")
        tmpFile.delete()
        file.delete() // if it stays, the next write replaces it
        return AccountsDto()
    }

    private fun write(accounts: AccountsDto) {
        file.absoluteFile.parentFile?.mkdirs()
        val tmp = tmpFile
        FileOutputStream(tmp).use { out ->
            out.write(json.encodeToString(AccountsDto.serializer(), accounts).toByteArray(StandardCharsets.UTF_8))
            out.fd.sync()
        }
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Serializable
    private class AccountsDto(val version: Long = VERSION, val accounts: List<AccountDto> = emptyList())

    @Serializable
    private class AccountDto(
        val accountId: String,
        val clientId: String,
        val token: String? = null,
        val servers: List<ServerDto> = emptyList(),
    )

    @Serializable
    private class ServerDto(val machineId: String, val token: String? = null, val address: String? = null)

    companion object {
        private const val VERSION = 1L

        /** `filesDir/plex/accounts.json`. */
        fun fileFor(filesDir: File): File = File(filesDir, "plex/accounts.json")

        private val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true // `version` must always be written
        }
    }
}
