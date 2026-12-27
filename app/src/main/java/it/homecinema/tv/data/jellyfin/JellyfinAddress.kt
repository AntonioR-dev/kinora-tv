package it.homecinema.tv.data.jellyfin

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Where a server may be: scheme, host, port and base path, with no user name and no query. It is only the reading
 * of a text: whether the host is on the home network is checked by [JellyfinHttp] when it is asked.
 */
class JellyfinAddress private constructor(internal val url: HttpUrl) {
    /** To be shown to the user and saved; [parse] reads it back. */
    val value: String get() = url.toString()

    val isHttps: Boolean get() = url.isHttps

    override fun equals(other: Any?) = other is JellyfinAddress && other.url == url
    override fun hashCode() = url.hashCode()
    override fun toString() = "JellyfinAddress"

    companion object {
        private const val HTTPS = "https"
        private const val HTTP = "http"
        private const val HTTPS_PORT = 443
        private const val HTTP_PORT = 80
        private const val SERVER_HTTPS_PORT = 8920
        private const val SERVER_HTTP_PORT = 8096

        /** One address written in full, scheme included; without a port, that of the scheme. */
        fun parse(value: String): JellyfinAddress? {
            val written = split(value) ?: return null
            val scheme = written.scheme ?: return null
            return build(scheme, written, written.port ?: if (scheme == HTTPS) HTTPS_PORT else HTTP_PORT)
        }

        /** The addresses to try, in order, for a text typed by the user. Empty if it cannot be read. */
        fun typed(input: String): List<JellyfinAddress> {
            val written = split(input) ?: return emptyList()
            val port = written.port
            val tries = when {
                // A bare home IP address: no certificate is expected for one, only the server's usual port.
                written.scheme == null && port == null && isHomeLiteral(written.host) ->
                    listOf(HTTP to SERVER_HTTP_PORT)
                written.scheme == HTTPS -> listOf(HTTPS to (port ?: HTTPS_PORT))
                written.scheme == HTTP && port != null -> listOf(HTTP to port)
                written.scheme == HTTP -> listOf(HTTP to HTTP_PORT, HTTP to SERVER_HTTP_PORT)
                port != null -> listOf(HTTPS to port, HTTP to port)
                else -> listOf(HTTPS to HTTPS_PORT, HTTPS to SERVER_HTTPS_PORT, HTTP to SERVER_HTTP_PORT)
            }
            return tries.mapNotNull { (scheme, number) -> build(scheme, written, number) }.distinct()
        }

        /**
         * The addresses to try for a server found on the network: the one it gave, as it is, then the usual port
         * of whoever answered, with the same base path.
         */
        fun discovered(address: String, sender: InetAddress): List<JellyfinAddress> {
            val given = parse(address)
            val fallback = HttpUrl.Builder()
                .scheme(HTTP)
                .host(checkNotNull(sender.hostAddress).substringBefore('%'))
                .port(SERVER_HTTP_PORT)
                .encodedPath(given?.url?.encodedPath ?: "/")
                .build()
            return listOfNotNull(given, JellyfinAddress(fallback)).distinct()
        }

        private fun isHomeLiteral(host: String): Boolean {
            val bare = host.removePrefix("[").removeSuffix("]")
            return isAddressLiteral(bare) && literalAddress(bare)?.let(::isHomeAddress) == true
        }

        private class Written(val scheme: String?, val host: String, val port: Int?, val path: String)

        /** Taken from the text itself: a URL class cannot tell a port left out from the usual one written. */
        private fun split(input: String): Written? {
            val text = input.trim()
            if (text.any { it.isWhitespace() || it.isISOControl() || it in "\\?#" }) return null
            val scheme = if ("://" in text) text.substringBefore("://").lowercase(Locale.ROOT) else null
            if (scheme != null && scheme != HTTP && scheme != HTTPS) return null
            val rest = if (scheme == null) text else text.substringAfter("://")
            val authority = rest.substringBefore('/')
            if ('@' in authority) return null
            var host = authority
            var port: String? = null
            if (authority.startsWith('[')) {
                val end = authority.indexOf(']')
                if (end < 0) return null
                host = authority.substring(0, end + 1)
                val after = authority.substring(end + 1)
                if (after.isNotEmpty()) {
                    if (!after.startsWith(':')) return null
                    port = after.drop(1)
                }
            } else if (authority.count { it == ':' } == 1) {
                host = authority.substringBefore(':')
                port = authority.substringAfter(':')
            } else if (':' in authority) {
                host = "[$authority]" // an IPv6 address typed without brackets, hence without a port
            }
            if (host.isEmpty()) return null
            val number = port?.let { it.toIntOrNull()?.takeIf { n -> n in 1..65535 } ?: return null }
            return Written(scheme, host, number, rest.substring(authority.length).trimEnd('/'))
        }

        private fun build(scheme: String, written: Written, port: Int): JellyfinAddress? =
            "$scheme://${written.host}:$port${written.path}".toHttpUrlOrNull()?.let(::JellyfinAddress)
    }
}

/** 10/8, 172.16/12, 192.168/16 and fc00::/7. Loopback, link-local and carrier-grade NAT are not home addresses. */
internal fun isHomeAddress(address: InetAddress): Boolean = when (address) {
    is Inet4Address -> address.isSiteLocalAddress
    is Inet6Address -> (address.address[0].toInt() and 0xfe) == 0xfc
    else -> false
}

/** A host that OkHttp connects to without asking its [Dns]: anything with ":", or made of digits and dots only. */
internal fun isAddressLiteral(host: String): Boolean = ':' in host || host.all { it in '0'..'9' || it == '.' }

/**
 * The address written in a literal host, nothing looked up. IPv4 only as four numbers: the shorter and the single
 * number forms stand for other addresses than they seem to, so they give null.
 */
internal fun literalAddress(host: String): InetAddress? {
    if (':' in host) return runCatching { InetAddress.getByName(host) }.getOrNull()
    val parts = host.split('.')
    if (parts.size != 4 || !parts.all { OCTET.matches(it) && it.toInt() <= 255 }) return null
    return InetAddress.getByAddress(ByteArray(4) { parts[it].toInt().toByte() })
}

private val OCTET = Regex("0|[1-9][0-9]{0,2}")

/** A name that resolves outside the home network. */
internal class NotHomeAddress : UnknownHostException()

/** Gives the addresses of a name only if every one of them is [allowed]. */
internal class HomeDns(
    private val resolver: Dns,
    private val allowed: (InetAddress) -> Boolean = ::isHomeAddress,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val found = resolver.lookup(hostname)
        if (found.isEmpty()) throw UnknownHostException()
        if (!found.all(allowed)) throw NotHomeAddress()
        return found
    }
}
