package it.homecinema.tv.data.smb

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ThreadLocalRandom

/** Asks a computer for its own name: NetBIOS node status request, RFC 1002 sections 4.2.17 and 4.2.18. */
object NetBiosName {
    const val PORT = 137

    private const val HEADER_SIZE = 12
    private const val ENTRY_SIZE = 18
    private const val NAME_SIZE = 15
    private const val TYPE_NBSTAT = 0x0021
    private const val CLASS_IN = 0x0001

    private const val FLAG_RESPONSE = 0x8000
    private const val MASK_RCODE = 0x000F

    private const val NAME_GROUP = 0x8000
    private const val NAME_DEREGISTERING = 0x1000
    private const val NAME_CONFLICT = 0x0800

    private const val SUFFIX_SERVER = 0x20
    private const val SUFFIX_WORKSTATION = 0x00

    /** Header with one question, about the wildcard name "*" in its first-level encoding. */
    fun request(id: Int): ByteArray {
        val packet = ByteArray(50)
        packet[0] = (id shr 8).toByte()
        packet[1] = id.toByte()
        packet[5] = 1 // QDCOUNT
        packet[12] = 0x20 // length of the encoded name
        // "*" (0x2A) is "CK"; each of the 15 padding zero bytes is "AA".
        val encoded = "CK" + "A".repeat(30)
        encoded.forEachIndexed { index, char -> packet[13 + index] = char.code.toByte() }
        packet[47] = TYPE_NBSTAT.toByte()
        packet[49] = CLASS_IN.toByte()
        return packet
    }

    /** The computer name in the response to the request [id]; null for anything else. */
    fun parse(data: ByteArray, length: Int, id: Int): String? {
        val size = length.coerceIn(0, data.size)
        fun byteAt(offset: Int) = data[offset].toInt() and 0xFF
        fun wordAt(offset: Int) = (byteAt(offset) shl 8) or byteAt(offset + 1)

        if (size < HEADER_SIZE || wordAt(0) != (id and 0xFFFF)) return null
        val flags = wordAt(2)
        if (flags and FLAG_RESPONSE == 0 || flags and MASK_RCODE != 0) return null
        if (wordAt(4) != 0 || wordAt(6) < 1) return null

        // The name of the record: labels ended by a zero, or a pointer. Pointers are not followed.
        var offset = HEADER_SIZE
        while (true) {
            if (offset >= size) return null
            val label = byteAt(offset)
            if (label == 0) {
                offset++
                break
            }
            if (label and 0xC0 == 0xC0) {
                offset += 2
                break
            }
            if (label > 63) return null
            offset += 1 + label
        }

        // TYPE, CLASS, TTL, RDLENGTH, then NUM_NAMES.
        if (offset + 11 > size) return null
        if (wordAt(offset) != TYPE_NBSTAT || wordAt(offset + 2) != CLASS_IN) return null
        val dataStart = offset + 10
        val end = minOf(size, dataStart + wordAt(offset + 8))
        if (dataStart >= end) return null
        val count = byteAt(dataStart)

        var workstation: Int? = null
        var server: Int? = null
        var entry = dataStart + 1
        var read = 0
        while (read < count && entry + ENTRY_SIZE <= end && server == null) {
            val suffix = byteAt(entry + NAME_SIZE)
            val nameFlags = wordAt(entry + NAME_SIZE + 1)
            if (nameFlags and (NAME_GROUP or NAME_DEREGISTERING or NAME_CONFLICT) == 0) {
                if (suffix == SUFFIX_SERVER) server = entry
                if (suffix == SUFFIX_WORKSTATION && workstation == null) workstation = entry
            }
            entry += ENTRY_SIZE
            read++
        }
        val chosen = server ?: workstation ?: return null

        var last = chosen + NAME_SIZE
        while (last > chosen && (byteAt(last - 1) == 0x20 || byteAt(last - 1) == 0)) last--
        if ((chosen until last).any { byteAt(it) !in 0x20..0x7E }) return null
        return cleanHostName(String(data, chosen, last - chosen, Charsets.US_ASCII), "")
    }

    /** Sends the request to [address] and waits for the answer. Blocking; null if there is none. */
    fun query(address: String, port: Int = PORT, timeoutMs: Int = 600, attempts: Int = 2): String? =
        try {
            DatagramSocket().use { socket ->
                // Connected: only datagrams from this computer are received.
                socket.connect(InetSocketAddress(address, port))
                // The same id on every attempt, so that a late answer to the first one still counts.
                val id = ThreadLocalRandom.current().nextInt(0x10000)
                val request = request(id)
                val buffer = ByteArray(1500)
                val response = DatagramPacket(buffer, buffer.size)
                repeat(attempts) {
                    socket.send(DatagramPacket(request, request.size))
                    val deadline = System.nanoTime() + timeoutMs * 1_000_000L
                    while (true) {
                        val left = deadline - System.nanoTime()
                        if (left <= 0) break
                        // Rounded up: a timeout of zero would mean waiting forever.
                        socket.soTimeout = ((left + 999_999) / 1_000_000).toInt()
                        response.length = buffer.size
                        try {
                            socket.receive(response)
                        } catch (_: SocketTimeoutException) {
                            break
                        }
                        parse(buffer, response.length, id)?.let { return it }
                    }
                }
                null
            }
        } catch (_: IOException) {
            null
        }
}
