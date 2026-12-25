package it.homecinema.tv.data.plex

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A code waiting to be typed at plex.tv/link. [clientId] was made for this sign-in: the token it yields belongs
 * to it, and both are saved together.
 */
class PlexPin(
    val id: Long,
    val code: String,
    val clientId: String,
    val expiresInS: Int,
    internal val deadlineMs: Long,
) {
    override fun toString() = "PlexPin"
}

sealed interface PinState {
    data object Waiting : PinState

    class Claimed(val token: AccountToken) : PinState {
        override fun toString() = "Claimed"
    }

    data object Expired : PinState

    data class RateLimited(val retryAfterS: Int?) : PinState

    /** plex.tv could not be reached or did not answer as expected: ask again later. */
    data object NetworkError : PinState
}

/** Sign-in and account questions to plex.tv. [clock] is a monotonic time in milliseconds. */
class PlexAuth(
    private val http: PlexHttp,
    private val newClientId: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** A short code. Throws [PlexException]. */
    suspend fun createPin(): PlexPin {
        val clientId = newClientId()
        val started = clock()
        val dto = decode<PinDto>(checked(http.plexTv(listOf("api", "v2", "pins"), clientId, post = true)))
        val id = dto.id ?: bad()
        val code = dto.code?.takeIf { it.isNotBlank() } ?: bad()
        val life = dto.expiresIn?.takeIf { it > 0 } ?: DEFAULT_PIN_LIFE_S
        return PlexPin(id, code, clientId, life, started + life * 1000L)
    }

    /** One question; the caller decides how often to ask. */
    suspend fun poll(pin: PlexPin): PinState {
        if (clock() >= pin.deadlineMs) return PinState.Expired
        return try {
            val response = http.plexTv(listOf("api", "v2", "pins", pin.id.toString()), pin.clientId)
            when (response.code) {
                200 -> decode<PinDto>(response).authToken?.takeIf { it.isNotBlank() }
                    ?.let { PinState.Claimed(AccountToken(it)) } ?: PinState.Waiting
                404, 410 -> PinState.Expired
                429 -> PinState.RateLimited(response.retryAfterS)
                else -> PinState.NetworkError
            }
        } catch (e: PlexException) {
            PinState.NetworkError
        }
    }

    /** The account's stable id (`uuid`). Throws [PlexException]. */
    suspend fun accountId(token: AccountToken, clientId: String): String {
        val response = checked(http.plexTv(listOf("api", "v2", "user"), clientId, token))
        return decode<UserDto>(response).uuid?.takeIf { it.isNotBlank() } ?: bad()
    }

    /**
     * The servers of the account that gave it a token. A server not reachable on the home network is listed with
     * no address. Throws [PlexException].
     */
    suspend fun servers(token: AccountToken, clientId: String): List<PlexServer> {
        val response = checked(
            http.plexTv(listOf("api", "v2", "resources"), clientId, token, mapOf("includeHttps" to "1")),
        )
        // One entry at a time: an unexpected one must not hide the others.
        return decode<JsonArray>(response).mapNotNull { element ->
            val r = entry<ResourceDto>(element) ?: return@mapNotNull null
            if (r.provides.orEmpty().split(',').none { it.trim() == "server" }) return@mapNotNull null
            val machineId = r.clientIdentifier?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val serverToken = r.accessToken?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val addresses = (r.connections as? JsonArray).orEmpty()
                .mapNotNull { entry<ConnectionDto>(it) }
                .filter { it.local && !it.relay }
                .mapNotNull { it.uri?.toHttpUrlOrNull() }
                .filter { it.isPlexDirect() }
                .distinct()
            PlexServer(machineId, r.name.orEmpty(), ServerToken(serverToken), addresses, r.owned.isTrue())
        }.distinctBy { it.machineId }
    }

    /** True, "true" or 1: an unexpected form must not hide the server. */
    private fun JsonElement?.isTrue() = (this as? JsonPrimitive)?.content.let { it == "true" || it == "1" }

    private fun checked(response: PlexResponse): PlexResponse = when (response.code) {
        in 200..299 -> response
        401 -> throw PlexException(PlexException.Kind.UNAUTHORIZED, 401)
        429 -> throw PlexException(PlexException.Kind.RATE_LIMITED, 429, response.retryAfterS)
        else -> throw PlexException(PlexException.Kind.HTTP, response.code)
    }

    private inline fun <reified T> decode(response: PlexResponse): T = try {
        json.decodeFromString<T>(response.body)
    } catch (e: IllegalArgumentException) { // SerializationException quotes the body: it is dropped
        bad()
    }

    private inline fun <reified T> entry(element: JsonElement): T? = try {
        json.decodeFromJsonElement<T>(element)
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun bad(): Nothing = throw PlexException(PlexException.Kind.BAD_RESPONSE)

    @Serializable
    private class PinDto(
        val id: Long? = null,
        val code: String? = null,
        val expiresIn: Int? = null,
        val authToken: String? = null,
    )

    @Serializable
    private class UserDto(val uuid: String? = null)

    @Serializable
    private class ResourceDto(
        val name: String? = null,
        val provides: String? = null,
        val clientIdentifier: String? = null,
        val accessToken: String? = null,
        val owned: JsonElement? = null,
        val connections: JsonElement? = null,
    )

    @Serializable
    private class ConnectionDto(val uri: String? = null, val local: Boolean = false, val relay: Boolean = false)

    private companion object {
        const val DEFAULT_PIN_LIFE_S = 900
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
