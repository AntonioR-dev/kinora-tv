package it.homecinema.tv.data.jellyfin

import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A code waiting to be approved from a client already signed in to the server. [device] was chosen for this
 * sign-in: the token it yields belongs to it, and both are saved together.
 */
class JellyfinQuickConnect internal constructor(
    val server: JellyfinFound,
    val code: String,
    internal val secret: String,
    internal val device: JellyfinDevice,
    /** Set when signing in again: no other user is accepted. */
    internal val expectedUserId: String?,
    internal val deadlineMs: Long,
    val expiresInS: Int,
) {
    /** Nothing more is to be had from this code: a token it gave may have been logged out already. */
    @Volatile internal var spent = false

    /** Held while the token is asked for, so that only one asks at a time. */
    internal val mutex = Mutex()

    override fun toString() = "JellyfinQuickConnect"
}

sealed interface JellyfinSignInStart {
    class Code(val pending: JellyfinQuickConnect) : JellyfinSignInStart {
        override fun toString() = "Code"
    }

    data object TooOld : JellyfinSignInStart

    /** Quick Connect is turned off on the server. */
    data object Disabled : JellyfinSignInStart

    data object NotAllowed : JellyfinSignInStart

    /** The account to sign in again belongs to another server. */
    data object OtherServer : JellyfinSignInStart

    /** A null [kind] is an answer that was not understood. */
    data class Failed(val kind: JellyfinException.Kind?) : JellyfinSignInStart
}

sealed interface JellyfinSignInState {
    data object Waiting : JellyfinSignInState

    /** Not saved yet. A caller that gives it up logs it out, see [JellyfinAuth.logout]. */
    class SignedIn(val account: JellyfinAccount, val userName: String) : JellyfinSignInState {
        override fun toString() = "SignedIn"
    }

    data object Expired : JellyfinSignInState
    data object Disabled : JellyfinSignInState

    /** The server does not let this user sign in from here, or not now. */
    data object NotAllowed : JellyfinSignInState

    /**
     * Approved by someone else than the user signing in again: [userName], for display. Logging that sign-in out
     * has been tried.
     */
    class WrongUser(val userName: String) : JellyfinSignInState {
        override fun toString() = "WrongUser"
    }

    data object OtherServer : JellyfinSignInState

    /** Ask again later. A null [kind] is an answer that was not understood. */
    data class Failed(val kind: JellyfinException.Kind?) : JellyfinSignInState
}

/** Quick Connect sign-in and logout. No password is ever sent. [clock] is a monotonic time in milliseconds. */
class JellyfinAuth(
    private val http: JellyfinHttp,
    private val newDeviceId: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /**
     * A new code at [server]. With [again], the sign-in of that account is renewed: same device identifier, and
     * only its user is accepted.
     */
    suspend fun start(
        server: JellyfinFound,
        deviceName: String,
        again: JellyfinAccount? = null,
    ): JellyfinSignInStart {
        if (again != null && again.serverId != server.serverId) return JellyfinSignInStart.OtherServer
        if (!isSupported(server.version)) return JellyfinSignInStart.TooOld
        val device = JellyfinDevice(deviceName, again?.deviceId ?: newDeviceId())
        val started = clock()
        val response = try {
            http.anonymous(
                server.address, device, listOf("QuickConnect", "Initiate"),
                method = JellyfinMethod.POST, brief = true,
            )
        } catch (e: JellyfinException) {
            return JellyfinSignInStart.Failed(e.kind)
        }
        return when (response.code) {
            200 -> {
                val dto = decode<QuickConnectDto>(response.body)
                val code = dto?.code?.takeIf(CODE::matches)
                val secret = dto?.secret?.takeIf { it.isNotBlank() }
                if (code == null || secret == null) {
                    JellyfinSignInStart.Failed(null)
                } else {
                    JellyfinSignInStart.Code(
                        JellyfinQuickConnect(
                            server, code, secret, device, again?.userId,
                            started + CODE_LIFE_S * 1000L, CODE_LIFE_S,
                        ),
                    )
                }
            }
            401 -> JellyfinSignInStart.Disabled
            403 -> JellyfinSignInStart.NotAllowed
            else -> JellyfinSignInStart.Failed(null)
        }
    }

    /**
     * One question; the caller decides how often to ask. Once approved, the token is obtained at once.
     *
     * A code that runs out, or a call that is cancelled, is given up with [abandon]. A caller that stops asking
     * between two calls calls [abandon] itself.
     */
    suspend fun poll(pending: JellyfinQuickConnect): JellyfinSignInState {
        if (pending.spent) return JellyfinSignInState.Expired
        if (clock() >= pending.deadlineMs) {
            abandon(pending)
            return JellyfinSignInState.Expired
        }
        val response = try {
            http.anonymous(
                pending.server.address,
                pending.device,
                listOf("QuickConnect", "Connect"),
                mapOf("secret" to pending.secret),
                brief = true,
            )
        } catch (e: JellyfinException) {
            return JellyfinSignInState.Failed(e.kind)
        } catch (e: CancellationException) {
            abandon(pending)
            throw e
        }
        if (response.code != 200) return refusal(response.code)
        return when (decode<QuickConnectDto>(response.body)?.authenticated) {
            true -> exchange(pending)
            false -> JellyfinSignInState.Waiting
            null -> JellyfinSignInState.Failed(null)
        }
    }

    /**
     * Gives up a sign-in. The code may have been approved without anyone here having seen it, or a token may have
     * been made whose answer was lost: the token is asked for and, if one comes, logged out. It cannot be
     * cancelled, takes [ABANDON_MS] at most once no one else is asking for the token, and never throws for what
     * the server does.
     *
     * It does nothing after [poll] has returned [JellyfinSignInState.SignedIn]: that token is given up with
     * [logout].
     */
    suspend fun abandon(pending: JellyfinQuickConnect) {
        if (pending.spent) return
        withContext(NonCancellable) { pending.mutex.withLock { abandonLocked(pending) } }
    }

    /** [abandon] for one who holds the lock of [pending] and cannot be cancelled. */
    private suspend fun abandonLocked(pending: JellyfinQuickConnect) {
        if (pending.spent) return
        // A real dispatcher, so that the time is real.
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(ABANDON_MS) {
                val outcome = obtainToken(pending)
                // A lost answer leaves the code open: asking again may still find the token.
                if (!outcome.lost) pending.spent = true
                logoutUnused(pending, outcome.state)
            }
        }
    }

    /**
     * Ends the token of [account] on the server, at its address. True if the server no longer accepts it; false,
     * never an exception, if it could not be told. It goes on if the caller is cancelled.
     */
    suspend fun logout(account: JellyfinAccount, deviceName: String): Boolean = withContext(NonCancellable) {
        val token = account.token
        val address = account.addresses.firstOrNull()
        token != null && address != null &&
            logout(address, account.serverId, JellyfinDevice(deviceName, account.deviceId), token.value)
    }

    /** The token of a sign-in that nobody is going to use. */
    private suspend fun logoutUnused(pending: JellyfinQuickConnect, state: JellyfinSignInState) {
        if (state !is JellyfinSignInState.SignedIn) return
        pending.spent = true
        val token = state.account.token ?: return
        logout(pending.server.address, pending.server.serverId, pending.device, token.value)
    }

    private suspend fun logout(
        address: JellyfinAddress,
        serverId: String,
        device: JellyfinDevice,
        token: String,
    ): Boolean = try {
        val connection = http.connect(address, serverId, token)
        if (connection == null) {
            false
        } else {
            val code = http.server(
                connection, device, listOf("Sessions", "Logout"), method = JellyfinMethod.POST, brief = true,
            ).code
            code in 200..299 || code == 401
        }
    } catch (e: JellyfinException) {
        false
    }

    /**
     * Not cancellable until the token is either returned or logged out: a request cut short could leave on the
     * server a token that no one knows about.
     */
    private suspend fun exchange(pending: JellyfinQuickConnect): JellyfinSignInState {
        val caller = currentCoroutineContext()
        return withContext(NonCancellable) {
            pending.mutex.withLock {
                // Given up while this call was waiting for its turn.
                val outcome = if (pending.spent) Outcome(JellyfinSignInState.Expired) else obtainToken(pending)
                if (outcome.lost) abandonLocked(pending)
                if (!caller.isActive) {
                    logoutUnused(pending, outcome.state)
                    throw CancellationException()
                }
                // Handed to the caller: from now on [abandon] must leave it alone.
                if (outcome.state is JellyfinSignInState.SignedIn) pending.spent = true
                // Asked again and logged out: the same code must not hand back a token that no longer works.
                if (outcome.lost && pending.spent) JellyfinSignInState.Expired else outcome.state
            }
        }
    }

    /** [lost]: the server may have made a token that was not read. */
    private class Outcome(val state: JellyfinSignInState, val lost: Boolean = false)

    /** Asks for the token. One that cannot be used is logged out before returning. */
    private suspend fun obtainToken(pending: JellyfinQuickConnect): Outcome {
        val server = pending.server
        val response = try {
            http.anonymous(
                server.address,
                pending.device,
                listOf("Users", "AuthenticateWithQuickConnect"),
                method = JellyfinMethod.POST,
                json = json.encodeToString(SecretDto.serializer(), SecretDto(pending.secret)),
                brief = true,
            )
        } catch (e: JellyfinException) {
            return Outcome(JellyfinSignInState.Failed(e.kind), lost = true)
        }
        if (response.code != 200) {
            val state = refusal(response.code)
            return Outcome(state, lost = state is JellyfinSignInState.Failed)
        }
        // The token first, field by field: whatever else is wrong with the answer, it must be logged out.
        val answer = try {
            json.parseToJsonElement(response.body) as? JsonObject
        } catch (e: IllegalArgumentException) { // SerializationException quotes the body: it is dropped
            null
        }
        val token = answer?.get("AccessToken").text()
            ?: return Outcome(JellyfinSignInState.Failed(null), lost = true)
        val serverId = answer?.get("ServerId").text()
        val user = answer?.get("User") as? JsonObject
        val userId = user?.get("Id").text()
        val name = user?.get("Name")
        val nameFits = name == null || name is JsonNull || (name as? JsonPrimitive)?.isString == true
        val problem = when {
            serverId == null || userId == null || !nameFits -> JellyfinSignInState.Failed(null)
            serverId != server.serverId -> JellyfinSignInState.OtherServer
            pending.expectedUserId != null && userId != pending.expectedUserId ->
                JellyfinSignInState.WrongUser(serverText(name.text().orEmpty()))
            else -> return Outcome(
                JellyfinSignInState.SignedIn(
                    JellyfinAccount(
                        server.serverId, userId, pending.device.id, JellyfinToken(token), listOf(server.address),
                        serverText(name.text().orEmpty()),
                    ),
                    serverText(name.text().orEmpty()),
                ),
            )
        }
        // The address may now give the id of the server that answered, not the expected one. The token came from
        // there, so asking under that id sends it nowhere new.
        pending.spent = true
        listOfNotNull(serverId, server.serverId).distinct()
            .firstOrNull { logout(server.address, it, pending.device, token) }
        return Outcome(problem)
    }

    /** A string that is not blank, or null. */
    private fun JsonElement?.text(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun refusal(code: Int): JellyfinSignInState = when (code) {
        401 -> JellyfinSignInState.Disabled
        403 -> JellyfinSignInState.NotAllowed
        404 -> JellyfinSignInState.Expired
        else -> JellyfinSignInState.Failed(null)
    }

    private inline fun <reified T> decode(body: String): T? = try {
        json.decodeFromString<T>(body)
    } catch (e: IllegalArgumentException) { // SerializationException quotes the body: it is dropped
        null
    }

    @Serializable
    private class QuickConnectDto(
        @SerialName("Code") val code: String? = null,
        @SerialName("Secret") val secret: String? = null,
        @SerialName("Authenticated") val authenticated: Boolean? = null,
    )

    @Serializable
    private class SecretDto(@SerialName("Secret") val secret: String)

    internal companion object {
        /** The life the server gives a code. */
        const val CODE_LIFE_S = 600
        const val ABANDON_MS = 45_000L
        private const val MIN_MAJOR = 12
        private val CODE = Regex("[0-9]{6}")

        private val json = Json { ignoreUnknownKeys = true }

        /** 12.0 or later, compared as numbers. A version that cannot be read is not accepted. */
        fun isSupported(version: String): Boolean {
            val parts = version.split('.')
            val major = parts.getOrNull(0)?.toIntOrNull() ?: return false
            // A major number alone is not a version a server gives.
            if (parts.getOrNull(1)?.takeWhile { it.isDigit() }?.toIntOrNull() == null) return false
            return major >= MIN_MAJOR
        }
    }
}
