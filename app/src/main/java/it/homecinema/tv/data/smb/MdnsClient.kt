package it.homecinema.tv.data.smb

import it.homecinema.tv.data.smb.MdnsMessage.Record
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ThreadLocalRandom

/** A computer that announced its SMB service with mDNS; [name] is the label of the service instance. */
data class Announced(val address: String, val name: String)

/**
 * Looks for `_smb._tcp.local` services (RFC 6763) from an ordinary port: responders then answer to this
 * socket alone (RFC 6762 section 6.7). What an answer leaves out is asked for by name.
 */
object MdnsClient {
    private val SERVICE = listOf("_smb", "_tcp", "local")
    private const val WINDOW_MS = 5_000L
    /** When the question is asked again, counted from the start. */
    private val REPEAT_MS = longArrayOf(0, 1_000, 2_500)

    private const val MAX_PACKETS = 256
    private const val MAX_QUERIES = 256
    private const val MAX_SERVICES = 64
    private const val MAX_ADDRESSES = 8

    /**
     * Blocking: asks [target] and calls [onFound] once for each address found, for [windowMs] or until the
     * socket is closed. [own] is this device's address.
     */
    fun search(
        socket: DatagramSocket,
        target: InetSocketAddress,
        own: String?,
        windowMs: Long = WINDOW_MS,
        onFound: (Announced) -> Unit,
    ) {
        val id = ThreadLocalRandom.current().nextInt(1, 0x10000)
        val found = Found(own)
        val asked = mutableSetOf<Pair<List<String>, Int>>()
        var queries = 0

        fun ask(name: List<String>, type: Int) {
            if (queries >= MAX_QUERIES) return
            val query = MdnsMessage.query(id, name, type) ?: return
            queries++
            try {
                socket.send(DatagramPacket(query, query.size, target))
            } catch (_: IOException) {
                // The network may not be ready yet: the next repeat tries again.
            }
        }

        try {
            val buffer = ByteArray(9000)
            val packet = DatagramPacket(buffer, buffer.size)
            val start = System.nanoTime()
            fun elapsed() = (System.nanoTime() - start) / 1_000_000
            var repeats = 0
            var packets = 0
            while (packets < MAX_PACKETS) {
                val now = elapsed()
                if (now >= windowMs) break
                if (repeats < REPEAT_MS.size && now >= REPEAT_MS[repeats]) {
                    repeats++
                    ask(SERVICE, MdnsMessage.TYPE_PTR)
                    found.missing().forEach { ask(it.first, it.second) }
                }
                val next = if (repeats < REPEAT_MS.size) minOf(REPEAT_MS[repeats], windowMs) else windowMs
                // Never zero, which would mean waiting forever.
                socket.soTimeout = (next - elapsed()).coerceAtLeast(1).toInt()
                packet.length = buffer.size
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                packets++
                val records = MdnsMessage.parse(buffer, packet.length, id) ?: continue
                found.add(records, packet.address?.hostAddress)
                found.newHosts().forEach(onFound)
                found.missing().forEach { if (asked.add(it)) ask(it.first, it.second) }
            }
        } catch (_: IOException) {
            // No network, or the socket was closed to stop the search.
        }
    }

    /** What the responses have said so far. Names are compared ignoring case. */
    private class Found(private val own: String?) {
        private class Instance(val name: List<String>) {
            var port: Int? = null
            var host: List<String>? = null
            var sender: String? = null
        }

        private val instances = LinkedHashMap<List<String>, Instance>()
        private val addresses = HashMap<List<String>, LinkedHashSet<String>>()
        private val reported = mutableSetOf<String>()

        private fun key(name: List<String>) = name.map { it.lowercase() }

        private fun isInstance(name: List<String>) =
            name.size == SERVICE.size + 1 && key(name.drop(1)) == SERVICE

        fun add(records: List<Record>, sender: String?) {
            // Pointers first: the other records of the same message refer to their instances.
            for (record in records) {
                if (record !is Record.Pointer || key(record.name) != SERVICE || !isInstance(record.target)) continue
                val key = key(record.target)
                if (instances.size < MAX_SERVICES) instances.getOrPut(key) { Instance(record.target) }
            }
            for (record in records) {
                when (record) {
                    is Record.Service -> instances[key(record.name)]?.let {
                        it.port = record.port
                        it.host = record.target
                        it.sender = sender
                    }
                    is Record.Address -> {
                        val name = key(record.name)
                        if (addresses.size >= MAX_SERVICES && name !in addresses) continue
                        val known = addresses.getOrPut(name) { LinkedHashSet() }
                        if (known.size < MAX_ADDRESSES) known += record.address
                    }
                    is Record.Pointer -> Unit
                }
            }
        }

        /** The questions still open: the service of an instance, then the address of its computer. */
        fun missing(): List<Pair<List<String>, Int>> = instances.values.mapNotNull { instance ->
            val host = instance.host
            when {
                host == null -> instance.name to MdnsMessage.TYPE_SRV
                instance.port == HostScanner.SMB_PORT && key(host) !in addresses -> host to MdnsMessage.TYPE_A
                else -> null
            }
        }

        /** The computers that have just become complete. */
        fun newHosts(): List<Announced> = instances.values.mapNotNull { instance ->
            val port = instance.port ?: return@mapNotNull null
            val host = instance.host ?: return@mapNotNull null
            val usable = addresses[key(host)].orEmpty().filter { usable(it, port, instance.sender) }
            // The address the answer came from is the one known to be reachable.
            val address = usable.firstOrNull { it == instance.sender } ?: usable.firstOrNull()
            if (address == null || !reported.add(address)) null else Announced(address, instance.name.first())
        }

        /** An address is believed only if it is the sender's own or on this device's /24 network. */
        private fun usable(address: String, port: Int, sender: String?): Boolean {
            // A literal: nothing is looked up.
            if (!isIpv4Literal(address)) return false
            if (acceptAnnounced(InetAddress.getByName(address), port, own) == null) return false
            return address == sender ||
                (own != null && address.substringBeforeLast('.') == own.substringBeforeLast('.'))
        }
    }
}
