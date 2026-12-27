package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.SecretBox
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class JellyfinToken(val value: String) {
    override fun equals(other: Any?) = other is JellyfinToken && other.value == value
    override fun hashCode() = value.hashCode()
    override fun toString() = "JellyfinToken"
}

/** One user of one server. */
class JellyfinAccountKey(val serverId: String, val userId: String) {
    override fun equals(other: Any?) =
        other is JellyfinAccountKey && other.serverId == serverId && other.userId == userId

    override fun hashCode() = 31 * serverId.hashCode() + userId.hashCode()
    override fun toString() = "JellyfinAccountKey"
}

/** A signed-in user of a server. A null [token] could not be decrypted: the user has to sign in again. */
class JellyfinAccount(
    val serverId: String,
    val userId: String,
    /** The identifier the token was obtained with. */
    val deviceId: String,
    val token: JellyfinToken?,
    /** Confirmed by the user. One entry for now. */
    val addresses: List<JellyfinAddress> = emptyList(),
    /** As the server names the user; only for display. Empty if it was not said. */
    val userName: String = "",
) {
    val key: JellyfinAccountKey get() = JellyfinAccountKey(serverId, userId)

    override fun toString() = "JellyfinAccount"
}

/** The file was written by a later version of the app: it is left as it is. */
class NewerJellyfinAccountsException : IOException("accounts of a newer version")

/**
 * The accounts in `filesDir/jellyfin/accounts.json`, one for each server and user. Tokens and addresses are
 * encrypted with [box]. Writes are atomic. A file of a newer version is not touched; one that cannot be
 * understood is deleted, leaving an empty `<file>.bad`, so that no token stays where nothing could remove it.
 * Use one instance per process.
 */
class JellyfinAccountStore(private val file: File, private val box: SecretBox) {
    private val mutex = Mutex()
    private val tmpFile get() = File(file.path + ".tmp")
    private val badFile get() = File(file.path + ".bad")

    suspend fun load(): List<JellyfinAccount> = locked { read().accounts.map(::unseal) }

    /**
     * For a sign-in: adds the account, or replaces the one of the same server and user. A null token or an empty
     * address list keeps what was saved for the same device identifier.
     *
     * Returns the replaced account if its token was obtained with another device identifier: the server still
     * accepts that token, so the caller logs it out. Once called, it completes and returns even if the caller is
     * cancelled meanwhile: the caller must pass what it gets to [JellyfinAuth.logout] with no suspension point
     * that can be cancelled in between.
     */
    suspend fun save(account: JellyfinAccount): JellyfinAccount? = changing {
        val saved = read()
        val old = saved.accounts.firstOrNull { it.isFor(account.key) }
        val same = old?.takeIf { it.deviceId == account.deviceId }
        // What was loaded and is saved back leaves the file's list alone: an address that could not be
        // decrypted is not in it, and must not be lost.
        val keepAddresses = same != null &&
            (account.addresses.isEmpty() || account.addresses == unseal(same).addresses)
        val entry = AccountDto(
            serverId = account.serverId,
            userId = account.userId,
            deviceId = account.deviceId,
            token = account.token?.let { box.encrypt(it.value) } ?: same?.token,
            addresses = if (keepAddresses) {
                same!!.addresses
            } else {
                account.addresses.map { AddressDto(box.encrypt(it.value)) }
            },
            userName = account.userName.takeIf { it.isNotEmpty() }?.let(box::encrypt) ?: same?.userName,
        )
        write(AccountsDto(accounts = saved.accounts.filter { !it.isFor(account.key) } + entry))
        old?.takeIf { it !== same }?.let(::unseal)?.takeIf { it.token != null }
    }

    /** False while no account has been saved: nothing is read or decrypted to tell. */
    suspend fun hasFile(): Boolean = locked { file.exists() }

    /** Returns the deleted account, for the caller to log it out; null if there was none. */
    suspend fun remove(key: JellyfinAccountKey): JellyfinAccount? = changing { keep { !it.isFor(key) }.firstOrNull() }

    /**
     * Deletes the accounts not in [keys] and returns them, as [remove]. Only those are decrypted, and nothing is
     * written if all are kept.
     */
    suspend fun retain(keys: Set<JellyfinAccountKey>): List<JellyfinAccount> = changing {
        keep { JellyfinAccountKey(it.serverId, it.userId) in keys }
    }

    /**
     * Replaces the address [from] of the sign-in made with [deviceId] by [to]. False, with nothing changed, if
     * that account is gone, was signed in to again with another identifier, or no longer has that address.
     */
    suspend fun moveAddress(
        key: JellyfinAccountKey,
        deviceId: String,
        from: JellyfinAddress,
        to: JellyfinAddress,
    ): Boolean = changing {
        val saved = read()
        val old = saved.accounts.firstOrNull { it.isFor(key) }
        if (old == null || old.deviceId != deviceId || unseal(old).addresses.firstOrNull() != from) {
            false
        } else {
            val moved = AccountDto(
                old.serverId, old.userId, old.deviceId, old.token, listOf(AddressDto(box.encrypt(to.value))),
                old.userName,
            )
            write(AccountsDto(accounts = saved.accounts.map { if (it === old) moved else it }))
            true
        }
    }

    private fun keep(wanted: (AccountDto) -> Boolean): List<JellyfinAccount> {
        val saved = read()
        val (left, gone) = saved.accounts.partition(wanted)
        if (gone.isNotEmpty()) write(AccountsDto(accounts = left))
        return gone.map(::unseal)
    }

    private fun AccountDto.isFor(key: JellyfinAccountKey) = serverId == key.serverId && userId == key.userId

    private fun unseal(a: AccountDto) = JellyfinAccount(
        serverId = a.serverId,
        userId = a.userId,
        deviceId = a.deviceId,
        token = open(a.token)?.let(::JellyfinToken),
        addresses = a.addresses.mapNotNull { open(it.url)?.let(JellyfinAddress::parse) },
        userName = open(a.userName).orEmpty(),
    )

    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(Dispatchers.IO) { block() } }

    /** A change that was asked for is made, and its result reaches the caller, cancelled or not. */
    private suspend fun <T> changing(block: () -> T): T = withContext(NonCancellable) { locked(block) }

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
        if (version != null && version > VERSION) throw NewerJellyfinAccountsException()
        val accounts = tree?.takeIf { version == VERSION }?.let {
            try {
                json.decodeFromJsonElement(AccountsDto.serializer(), it)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        if (accounts != null) return accounts
        // What may hold a token goes first: the marker is only a trace and may fail.
        file.delete() // if it stays, the next write replaces it
        tmpFile.delete()
        runCatching { badFile.writeText("") }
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
        val serverId: String,
        val userId: String,
        val deviceId: String,
        val token: String? = null,
        val addresses: List<AddressDto> = emptyList(),
        val userName: String? = null,
    )

    /** An object, so that later versions can say more about an address without a new format. */
    @Serializable
    private class AddressDto(val url: String? = null)

    companion object {
        private const val VERSION = 1L

        /** `filesDir/jellyfin/accounts.json`. */
        fun fileFor(filesDir: File): File = File(filesDir, "jellyfin/accounts.json")

        private val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true // `version` must always be written
        }
    }
}
