package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.smb.HostScanner
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A server that announced itself but whose certificate or TLS was refused: it is to be said, not stepped over. */
class JellyfinRefused(
    val serverName: String,
    val address: JellyfinAddress,
    val kind: JellyfinException.Kind,
    /** As announced, and not checked: only to say which known server this may be. Nothing is sent because of it. */
    val serverId: String,
) {
    override fun toString() = "JellyfinRefused(${kind.name})"
}

class JellyfinSearch(val servers: List<JellyfinFound>, val refused: List<JellyfinRefused>) {
    override fun toString() = "JellyfinSearch(${servers.size}, ${refused.size})"
}

/** One datagram received in reply to the search. */
internal class DiscoveryAnswer(val sender: InetAddress, val text: String) {
    override fun toString() = "DiscoveryAnswer"
}

/** The answers kept from one search. Those not [accepted] do not count towards the limits. */
internal class DiscoveryAnswers(private val accepted: (InetAddress) -> Boolean) {
    private val found = LinkedHashMap<Pair<InetAddress, String>, DiscoveryAnswer>()
    private val perSender = HashMap<InetAddress, Int>()

    val isFull: Boolean get() = found.size >= UdpSearch.MAX_ANSWERS

    fun add(sender: InetAddress, text: String) {
        if (isFull || !accepted(sender)) return
        val key = sender to text
        val count = perSender[sender] ?: 0
        if (key in found || count >= UdpSearch.MAX_PER_SENDER) return
        perSender[sender] = count + 1
        found[key] = DiscoveryAnswer(sender, text)
    }

    fun toList(): List<DiscoveryAnswer> = found.values.toList()
}

/**
 * Asks the network who is a Jellyfin server and waits [waitMs] in all, however much arrives. [target] is
 * replaced in tests only. A network that cannot be written to gives no answers.
 */
internal class UdpSearch(
    private val target: InetSocketAddress = InetSocketAddress(InetAddress.getByAddress(ByteArray(4) { -1 }), PORT),
    private val waitMs: Long = WAIT_MS,
    private val accepted: (InetAddress) -> Boolean = ::isHomeAddress,
) {
    suspend fun ask(): List<DiscoveryAnswer> = withContext(Dispatchers.IO) {
        val answers = DiscoveryAnswers(accepted)
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = POLL_MS
                val question = QUESTION.toByteArray()
                socket.send(DatagramPacket(question, question.size, target))
                val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs)
                val buffer = ByteArray(MAX_BYTES + 1) // one more, to tell a longer datagram apart
                while (isActive && System.nanoTime() < deadline && !answers.isFull) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    if (packet.length > MAX_BYTES) continue
                    answers.add(packet.address, String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
                }
            }
        } catch (_: IOException) {
            // No network, or broadcast refused: the port scan is left.
        }
        ensureActive()
        answers.toList()
    }

    internal companion object {
        const val PORT = 7359
        const val QUESTION = "who is JellyfinServer?"
        const val MAX_BYTES = 4096
        const val MAX_ANSWERS = 64
        const val MAX_PER_SENDER = 4
        const val WAIT_MS = 1500L
        private const val POLL_MS = 100
    }
}

private const val SCAN_PORT = 8096

/** The hosts of [hosts] that accept a connection on the server's usual port. */
private suspend fun scanServerPort(hosts: List<String>): List<String> = withContext(Dispatchers.IO) {
    val found = mutableListOf<String>()
    HostScanner.scan(hosts, port = SCAN_PORT, isCancelled = { !isActive }) { found += it }
    ensureActive()
    found
}

/**
 * Looks for servers on the home network: first those that answer the broadcast, then those listening on port
 * 8096. Each is asked, without a token, who it is, and only those that answer as expected are listed. Nothing an
 * answer says is trusted. [search], [scan] and [allowed] are replaced in tests only.
 */
class JellyfinDiscovery internal constructor(
    private val http: JellyfinHttp,
    private val search: suspend () -> List<DiscoveryAnswer>,
    private val scan: suspend (List<String>) -> List<String>,
    private val allowed: (InetAddress) -> Boolean,
) {
    constructor(http: JellyfinHttp) : this(http, UdpSearch()::ask, ::scanServerPort, ::isHomeAddress)

    private class Checked(
        val sender: InetAddress,
        val found: JellyfinFound? = null,
        val refused: JellyfinRefused? = null,
    )

    /** [ownAddress] is this device's IPv4 address on the home network; without it there is no port scan. */
    suspend fun find(ownAddress: String?): JellyfinSearch = coroutineScope {
        val checks = Semaphore(MAX_CHECKS) // answers cost nothing to send, asking who sent them does
        val announced = search()
            .filter { allowed(it.sender) }
            .mapNotNull { answer -> read(answer.text)?.let { answer.sender to it } }
            .map { (sender, dto) -> async { checks.withPermit { check(sender, dto) } } }
            .awaitAll()
        val refused = announced.filter { it.refused != null }
        // Where a certificate was refused: the host that was asked and the one that announced it.
        val refusedHosts = refused.flatMap { listOf(it.sender.hostAddress, it.refused?.address?.url?.host) }.toSet()
        // A host already dealt with is not asked again.
        val known = announced.filter { it.found != null }.map { it.sender.hostAddress }.toSet() + refusedHosts
        val targets = ownAddress?.let(HostScanner::neighbours).orEmpty().filter { it !in known }
        val scanned = if (targets.isEmpty()) {
            emptyList()
        } else {
            scan(targets).map { host -> async { checks.withPermit { probe(host) } } }.awaitAll()
        }
        JellyfinSearch(
            servers = (announced.mapNotNull { it.found } + scanned.filterNotNull())
                // A host whose certificate was refused is not offered over plain HTTP, however it was found.
                // Only the host counts: an id claimed in an answer must not hide a server elsewhere.
                .filterNot { !it.address.isHttps && it.address.url.host in refusedHosts }
                // Only after the check, and by address too: an answer that copies an id must not hide the server.
                .distinctBy { it.serverId to it.address },
            refused = refused.mapNotNull { it.refused }.distinctBy { it.address to it.kind },
        )
    }

    private suspend fun check(sender: InetAddress, answer: AnswerDto): Checked {
        val candidates = JellyfinAddress.discovered(answer.address, sender)
        return try {
            Checked(sender, found = http.find(candidates, expectedId = answer.id))
        } catch (e: JellyfinException) {
            if (e.kind == JellyfinException.Kind.CERTIFICATE || e.kind == JellyfinException.Kind.TLS) {
                Checked(sender, refused = JellyfinRefused(serverText(answer.name), candidates.first(), e.kind, answer.id))
            } else {
                Checked(sender)
            }
        }
    }

    private suspend fun probe(host: String): JellyfinFound? {
        val address = JellyfinAddress.parse("http://$host:$SCAN_PORT") ?: return null
        return try {
            http.find(listOf(address))
        } catch (e: JellyfinException) {
            null
        }
    }

    private fun read(text: String): AnswerDto? = try {
        json.decodeFromString<AnswerDto>(text).takeIf { it.id.isNotBlank() }
    } catch (e: IllegalArgumentException) { // SerializationException quotes the text: it is dropped
        null
    }

    @Serializable
    private class AnswerDto(
        @SerialName("Id") val id: String,
        @SerialName("Address") val address: String = "",
        @SerialName("Name") val name: String = "",
    )

    private companion object {
        const val MAX_CHECKS = 8
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
