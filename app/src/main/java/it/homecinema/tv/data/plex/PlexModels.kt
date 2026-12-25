package it.homecinema.tv.data.plex

import java.io.IOException
import okhttp3.HttpUrl

/*
 * Nothing here may put a token, PIN, host, server name, account or client identifier in a `toString()` or in an
 * exception. Tokens are opaque strings. The account token and a server token are different types even though
 * they are equal on an owned server: the type, never the value, decides where a token may be sent.
 */

/** The plex.tv token of an account. Sent to plex.tv only. */
class AccountToken(val value: String) {
    override fun equals(other: Any?) = other is AccountToken && other.value == value
    override fun hashCode() = value.hashCode()
    override fun toString() = "AccountToken"
}

/** The token one server accepts, as listed by plex.tv. Sent to that server only. */
class ServerToken(val value: String) {
    override fun equals(other: Any?) = other is ServerToken && other.value == value
    override fun hashCode() = value.hashCode()
    override fun toString() = "ServerToken"
}

/** A server of an account. [addresses] are candidates: none is trusted before [PlexHttp.connect]. */
class PlexServer(
    val machineId: String,
    val name: String,
    val token: ServerToken,
    val addresses: List<HttpUrl>,
    /** False for a server shared with the account by someone else. */
    val owned: Boolean = false,
) {
    override fun toString() = "PlexServer"
}

/** A failed Plex request. It carries a kind and an HTTP status only: no message from the network, no cause. */
class PlexException(val kind: Kind, val code: Int = 0, val retryAfterS: Int? = null) : IOException(kind.name) {
    /** [RENEWAL_FAILED]: the server refused the token, so it is there, but no other one could be had. */
    enum class Kind {
        NETWORK, UNAUTHORIZED, RATE_LIMITED, HTTP, BAD_RESPONSE, INVALID_REQUEST, NO_SERVER, RENEWAL_FAILED
    }

    override fun toString() = "PlexException(${kind.name}, $code)"
}

/**
 * True for the only addresses a server is reached at: HTTPS to a `plex.direct` name of a private address, nothing
 * else in the URL.
 */
internal fun HttpUrl.isPlexDirect(): Boolean =
    isHttps && plexDirectAddress(host) != null && username.isEmpty() && password.isEmpty() &&
        encodedPath == "/" && query == null && fragment == null
