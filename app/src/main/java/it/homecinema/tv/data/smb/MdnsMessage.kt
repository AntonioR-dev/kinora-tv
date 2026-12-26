package it.homecinema.tv.data.smb

import java.io.ByteArrayOutputStream

/**
 * The part of DNS messages that service discovery needs: RFC 1035 section 4, with the multicast rules of
 * RFC 6762. A name is the list of its labels, since a service instance label may contain dots.
 */
object MdnsMessage {
    const val TYPE_A = 1
    const val TYPE_PTR = 12
    const val TYPE_SRV = 33

    private const val CLASS_IN = 1
    /** In a question: a unicast answer is welcome (RFC 6762 section 5.4). */
    private const val UNICAST_RESPONSE = 0x8000

    private const val HEADER_SIZE = 12
    private const val FLAG_RESPONSE = 0x8000
    private const val MASK_OPCODE = 0x7800
    private const val MASK_RCODE = 0x000F

    private const val MAX_LABEL = 63
    private const val MAX_NAME = 255
    private const val MAX_JUMPS = 16
    private const val MAX_RECORDS = 256

    sealed interface Record {
        val name: List<String>

        data class Pointer(override val name: List<String>, val target: List<String>) : Record

        data class Service(override val name: List<String>, val port: Int, val target: List<String>) : Record

        /** [address] in dotted form. */
        data class Address(override val name: List<String>, val address: String) : Record
    }

    /** A query with one question; null if [name] cannot be encoded. */
    fun query(id: Int, name: List<String>, type: Int): ByteArray? {
        val labels = name.map { it.toByteArray(Charsets.UTF_8) }
        if (labels.any { it.isEmpty() || it.size > MAX_LABEL } || labels.sumOf { it.size + 1 } >= MAX_NAME) return null
        val out = ByteArrayOutputStream()
        fun word(value: Int) {
            out.write(value shr 8)
            out.write(value)
        }
        word(id)
        word(0) // flags
        word(1) // QDCOUNT
        word(0)
        word(0)
        word(0)
        labels.forEach {
            out.write(it.size)
            out.write(it)
        }
        out.write(0)
        word(type)
        word(UNICAST_RESPONSE or CLASS_IN)
        return out.toByteArray()
    }

    /**
     * The records of a response to the queries with [id], from all its sections; null if it is not one. A
     * message cut short or damaged gives the records read before the damage. Records of other types, and
     * those being withdrawn (TTL 0), are left out.
     */
    fun parse(data: ByteArray, length: Int, id: Int): List<Record>? {
        val size = length.coerceIn(0, data.size)
        fun byteAt(offset: Int) = data[offset].toInt() and 0xFF
        fun wordAt(offset: Int) = (byteAt(offset) shl 8) or byteAt(offset + 1)

        if (size < HEADER_SIZE || wordAt(0) != (id and 0xFFFF)) return null
        val flags = wordAt(2)
        if (flags and FLAG_RESPONSE == 0 || flags and (MASK_OPCODE or MASK_RCODE) != 0) return null

        val records = mutableListOf<Record>()
        var offset = HEADER_SIZE
        repeat(wordAt(4)) {
            val name = readName(data, size, offset) ?: return records
            offset = name.end + 4
            if (offset > size) return records
        }
        val count = minOf(wordAt(6) + wordAt(8) + wordAt(10), MAX_RECORDS)
        repeat(count) {
            val name = readName(data, size, offset) ?: return records
            val fixed = name.end
            if (fixed + 10 > size) return records
            val type = wordAt(fixed)
            // The top bit of the class is the cache flush flag.
            val recordClass = wordAt(fixed + 2) and 0x7FFF
            val alive = wordAt(fixed + 4) != 0 || wordAt(fixed + 6) != 0
            val start = fixed + 10
            val end = start + wordAt(fixed + 8)
            if (end > size) return records
            offset = end
            if (recordClass != CLASS_IN || !alive) return@repeat
            when (type) {
                TYPE_A -> if (end - start == 4) {
                    records += Record.Address(name.labels, (start until end).joinToString(".") { byteAt(it).toString() })
                }
                TYPE_PTR -> {
                    val target = readName(data, size, start)
                    if (target != null && target.end <= end) records += Record.Pointer(name.labels, target.labels)
                }
                // Priority, weight, port, target.
                TYPE_SRV -> if (end - start > 6) {
                    val target = readName(data, size, start + 6)
                    if (target != null && target.end <= end) {
                        records += Record.Service(name.labels, wordAt(start + 4), target.labels)
                    }
                }
            }
        }
        return records
    }

    private class Name(val labels: List<String>, val end: Int)

    /** The name at [start] and the offset that follows it; null if malformed. */
    private fun readName(data: ByteArray, size: Int, start: Int): Name? {
        val labels = mutableListOf<String>()
        var offset = start
        var end = -1
        var jumps = 0
        var total = 1
        while (true) {
            if (offset >= size) return null
            val length = data[offset].toInt() and 0xFF
            when {
                length == 0 -> return Name(labels, if (end < 0) offset + 1 else end)
                length and 0xC0 == 0xC0 -> {
                    if (offset + 1 >= size || ++jumps > MAX_JUMPS) return null
                    val target = ((length and 0x3F) shl 8) or (data[offset + 1].toInt() and 0xFF)
                    // Only backwards; a label can still lead to a loop, which MAX_JUMPS and MAX_NAME stop.
                    if (target >= offset) return null
                    if (end < 0) end = offset + 2
                    offset = target
                }
                length > MAX_LABEL -> return null
                else -> {
                    total += length + 1
                    if (total > MAX_NAME || offset + 1 + length > size) return null
                    labels += String(data, offset + 1, length, Charsets.UTF_8)
                    offset += 1 + length
                }
            }
        }
    }
}
