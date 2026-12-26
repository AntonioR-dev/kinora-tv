package it.homecinema.tv.data.smb

import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/** Where a computer's name came from, lowest to highest: a name is replaced only by a higher origin. */
enum class NameOrigin { DNS, NETBIOS, MDNS }

data class HostName(val text: String, val origin: NameOrigin)

/** A computer found on the local network. */
data class FoundHost(val address: String, val name: HostName?)

private const val MAX_NAME_CODE_POINTS = 63

/** Strict dotted IPv4 literal: four numbers from 0 to 255. */
fun isIpv4Literal(text: String): Boolean {
    val parts = text.split('.')
    return parts.size == 4 && parts.all { part ->
        part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255
    }
}

/**
 * A name announced by another computer, made safe to show: one line, no invisible characters, bounded length.
 * Null if nothing usable is left or if it is just an address.
 */
fun cleanHostName(raw: String?, address: String): String? {
    if (raw == null) return null
    val text = StringBuilder()
    var pendingSpace = false
    var index = 0
    while (index < raw.length) {
        val code = raw.codePointAt(index)
        index += Character.charCount(code)
        if (Character.isWhitespace(code) || Character.isSpaceChar(code)) {
            pendingSpace = text.isNotEmpty()
            continue
        }
        val type = Character.getType(code).toByte()
        // An unpaired surrogate is read as a code point of the SURROGATE category.
        if (type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE) continue
        if (pendingSpace) text.append(' ')
        pendingSpace = false
        text.appendCodePoint(code)
    }
    var name = text.toString().removeSuffix(".").trim()
    if (name.codePointCount(0, name.length) > MAX_NAME_CODE_POINTS) {
        name = name.substring(0, name.offsetByCodePoints(0, MAX_NAME_CODE_POINTS)).trim()
    }
    return name.takeIf { it.isNotEmpty() && it != address && !isIpv4Literal(it) }
}

/** The name to keep: [new] wins only if its origin ranks strictly higher than [old]'s. */
fun mergeName(old: HostName?, new: HostName?): HostName? =
    if (new != null && (old == null || new.origin > old.origin)) new else old

/**
 * Updates the host at [address] in place; an unknown address goes to the end, and only if [mayAdd].
 * The list never holds an address twice: the screen uses it as the key of its tiles.
 */
fun MutableList<FoundHost>.offer(address: String, name: HostName?, mayAdd: Boolean) {
    val index = indexOfFirst { it.address == address }
    if (index < 0) {
        if (mayAdd) add(FoundHost(address, name))
        return
    }
    val host = this[index]
    val merged = mergeName(host.name, name)
    if (merged != host.name) this[index] = FoundHost(address, merged)
}

/**
 * The address of a computer that announced itself, if it can be listed: a private IPv4 address other than
 * [own], with the SMB service on the usual port.
 */
fun acceptAnnounced(address: InetAddress, port: Int, own: String?): String? {
    if (address !is Inet4Address || port != HostScanner.SMB_PORT) return null
    val text = address.hostAddress ?: return null
    return text.takeIf { it != own && HostScanner.isPrivateAddress(it) }
}

/** Names found by the last search, for the sign-in screen. In memory only. */
object RecentHostNames {
    private val names = ConcurrentHashMap<String, HostName>()

    operator fun get(address: String): HostName? = names[address]

    fun put(address: String, name: HostName) {
        names.merge(address, name) { old, new -> mergeName(old, new) }
    }

    fun clear() = names.clear()
}
