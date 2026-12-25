package it.homecinema.tv.data.plex

import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import okhttp3.Dns

/**
 * Turns `192-168-1-20.<hash>.plex.direct` into the address written in it, without asking the network. The
 * certificate is still checked against the host name. Any other name fails: the system's resolver is never used.
 */
internal object PlexDirectDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        listOf(plexDirectAddress(hostname) ?: throw UnknownHostException())
}

/**
 * The address in a `plex.direct` name, or null if the name is malformed or the address is not a private or
 * link-local one. Loopback, carrier-grade NAT and public addresses are refused.
 */
internal fun plexDirectAddress(host: String): InetAddress? {
    val labels = host.lowercase(Locale.ROOT).split('.')
    if (labels.size != 4 || labels[2] != "plex" || labels[3] != "direct" || !HASH.matches(labels[1])) return null
    val bytes = ipv4(labels[0]) ?: ipv6(labels[0]) ?: return null
    // From bytes: nothing is looked up.
    val address = InetAddress.getByAddress(host, bytes)
    val private = if (address is Inet4Address) {
        address.isSiteLocalAddress || address.isLinkLocalAddress
    } else {
        (address.address[0].toInt() and 0xfe) == 0xfc || address.isLinkLocalAddress // fc00::/7
    }
    return address.takeIf { private }
}

private val HASH = Regex("[a-z0-9]+")
private val OCTET = Regex("0|[1-9][0-9]{0,2}")
private val GROUP = Regex("[0-9a-f]{1,4}")

private fun ipv4(label: String): ByteArray? {
    val parts = label.split('-')
    if (parts.size != 4 || !parts.all { OCTET.matches(it) && it.toInt() <= 255 }) return null
    return ByteArray(4) { parts[it].toInt().toByte() }
}

/** An IPv6 address with "-" in place of ":", so "--" is the "::" of the usual form. */
private fun ipv6(label: String): ByteArray? {
    val halves = label.split("--")
    if (halves.size > 2) return null
    val (head, tail) = halves.map { if (it.isEmpty()) emptyList() else it.split('-') }
        .let { it[0] to it.getOrElse(1) { emptyList() } }
    val written = head.size + tail.size
    if (if (halves.size == 1) written != 8 else written > 7) return null
    if (!(head + tail).all { GROUP.matches(it) }) return null
    val groups = head + List(8 - written) { "0" } + tail
    return ByteArray(16) { (groups[it / 2].toInt(16) shr if (it % 2 == 0) 8 else 0).toByte() }
}
