package it.homecinema.tv.data.smb

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A share as returned by NetrShareEnum (level 1), names exactly as sent by the server. */
data class RawShare(val name: String, val type: Long, val remark: String)

/**
 * Minimal DCE/RPC client for the SRVSVC service (MS-SRVS) over the "srvsvc" named pipe, enough to list
 * the shares of a PC with NetrShareEnum level 1. Pure and without dependencies: smbj has no share
 * enumeration. Everything malformed or truncated ends in an [IOException], never in an index error.
 */
object Srvsvc {
    const val PTYPE_REQUEST = 0
    const val PTYPE_RESPONSE = 2
    const val PTYPE_FAULT = 3
    const val PTYPE_BIND = 11
    const val PTYPE_BIND_ACK = 12
    const val PFC_FIRST_FRAG = 0x01
    const val PFC_LAST_FRAG = 0x02
    const val HEADER_SIZE = 16
    const val RESPONSE_HEADER_SIZE = 24
    const val OPNUM_NET_SHARE_ENUM = 15
    const val MAX_FRAG = 4280

    /** Call id of the share enumeration request (the bind uses 1). */
    const val SHARE_ENUM_CALL_ID = 2
    private const val MAX_PDU = 1 shl 20

    private const val MAX_ENTRIES = 4096
    private const val MAX_STRING_CHARS = 4096

    private fun buffer(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    private fun putUuid(b: ByteBuffer, uuid: String) {
        val parts = uuid.split('-')
        b.putInt(parts[0].toLong(16).toInt())
        b.putShort(parts[1].toInt(16).toShort())
        b.putShort(parts[2].toInt(16).toShort())
        val rest = parts[3] + parts[4]
        for (i in 0 until 8) b.put(rest.substring(i * 2, i * 2 + 2).toInt(16).toByte())
    }

    private fun header(b: ByteBuffer, type: Int, fragLen: Int, callId: Int) {
        b.put(5).put(0).put(type.toByte()).put((PFC_FIRST_FRAG or PFC_LAST_FRAG).toByte())
        b.put(0x10).put(0).put(0).put(0) // data representation: little endian, ASCII, IEEE
        b.putShort(fragLen.toShort()).putShort(0).putInt(callId)
    }

    /** Bind to SRVSVC 3.0 with NDR 2.0 as the transfer syntax. */
    fun bindPdu(callId: Int): ByteArray {
        val size = HEADER_SIZE + 12 + 44
        val b = buffer(size)
        header(b, PTYPE_BIND, size, callId)
        b.putShort(MAX_FRAG.toShort()).putShort(MAX_FRAG.toShort()).putInt(0)
        b.put(1).put(0).put(0).put(0) // one context item
        b.putShort(0).put(1).put(0) // context id 0, one transfer syntax
        putUuid(b, "4b324fc8-1670-01d3-1278-5a47bf6ee188")
        b.putShort(3).putShort(0)
        putUuid(b, "8a885d04-1ceb-11c9-9fe8-08002b104860")
        b.putInt(2)
        return b.array()
    }

    /** NetrShareEnum request (opnum 15), level 1, unlimited buffer. */
    fun shareEnumPdu(callId: Int, serverName: String): ByteArray {
        val chars = serverName.length + 1
        val nameBytes = chars * 2
        val namePadded = (nameBytes + 3) and 3.inv()
        val stubSize = 4 + 12 + namePadded + 4 + 4 + 4 + 4 + 4 + 4 + 4 + 4
        val size = RESPONSE_HEADER_SIZE + stubSize
        val b = buffer(size)
        header(b, PTYPE_REQUEST, size, callId)
        b.putInt(stubSize).putShort(0).putShort(OPNUM_NET_SHARE_ENUM.toShort())
        b.putInt(0x00020000) // ServerName: unique pointer
        b.putInt(chars).putInt(0).putInt(chars)
        for (c in serverName) b.putShort(c.code.toShort())
        b.putShort(0)
        while (b.position() % 4 != 0) b.put(0)
        b.putInt(1) // Level
        b.putInt(1) // union switch
        b.putInt(0x00020004) // pointer to SHARE_INFO_1_CONTAINER
        b.putInt(0).putInt(0) // EntriesRead = 0, Buffer = null
        b.putInt(-1) // PreferedMaximumLength
        b.putInt(0x00020008).putInt(0) // ResumeHandle
        return b.array()
    }

    private fun view(bytes: ByteArray): ByteBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    private fun checkHeader(pdu: ByteArray): ByteBuffer {
        if (pdu.size < HEADER_SIZE) throw IOException("Truncated RPC header")
        val b = view(pdu)
        if (b.get(0).toInt() != 5) throw IOException("Unexpected RPC version")
        val fragLen = b.getShort(8).toInt() and 0xFFFF
        if (fragLen < HEADER_SIZE || fragLen > pdu.size) throw IOException("Truncated RPC fragment")
        return b
    }

    fun packetType(pdu: ByteArray): Int = checkHeader(pdu).get(2).toInt() and 0xFF

    /** True if the fragment carries PFC_LAST_FRAG. */
    fun isLastFragment(pdu: ByteArray): Boolean = checkHeader(pdu).get(3).toInt() and PFC_LAST_FRAG != 0

    /** Checks that the server accepted the context (result 0) and the NDR transfer syntax. */
    fun parseBindAck(bytes: ByteArray) {
        val b = checkHeader(bytes)
        val type = b.get(2).toInt() and 0xFF
        if (type != PTYPE_BIND_ACK) throw IOException("Bind refused (type $type)")
        // max_xmit(2) max_recv(2) assoc(4) secondary addr: len(2) + string, pad to 4, n_results(1)+3 pad, result(2) reason(2)
        var pos = HEADER_SIZE + 8
        if (bytes.size < pos + 2) throw IOException("Truncated bind ack")
        val addrLen = b.getShort(pos).toInt() and 0xFFFF
        pos += 2 + addrLen
        pos = (pos + 3) and 3.inv()
        if (bytes.size < pos + 4 + 4) throw IOException("Truncated bind ack")
        val results = b.get(pos).toInt() and 0xFF
        if (results < 1) throw IOException("Bind ack without results")
        val result = b.getShort(pos + 4).toInt() and 0xFFFF
        if (result != 0) throw IOException("Bind context rejected ($result)")
    }

    /**
     * Joins the stub data of response fragments (complete PDUs, in order) up to the one with PFC_LAST_FRAG.
     * A fault or a missing last fragment is an error.
     */
    fun reassemble(fragments: List<ByteArray>, expectedCallId: Int = SHARE_ENUM_CALL_ID): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (pdu in fragments) {
            val b = checkHeader(pdu)
            val type = b.get(2).toInt() and 0xFF
            if (type == PTYPE_FAULT) throw IOException("RPC fault")
            if (type != PTYPE_RESPONSE) throw IOException("Unexpected RPC packet ($type)")
            if (b.getInt(12) != expectedCallId) throw IOException("Unexpected RPC call id")
            val fragLen = b.getShort(8).toInt() and 0xFFFF
            val authLen = b.getShort(10).toInt() and 0xFFFF
            if (authLen != 0) throw IOException("Authenticated RPC not supported")
            if (fragLen < RESPONSE_HEADER_SIZE) throw IOException("Truncated RPC response")
            out.write(pdu, RESPONSE_HEADER_SIZE, fragLen - RESPONSE_HEADER_SIZE)
            if (b.get(3).toInt() and PFC_LAST_FRAG != 0) return out.toByteArray()
        }
        throw IOException("Missing last RPC fragment")
    }

    /**
     * Splits what the pipe returns into complete PDUs by frag_length (bytes 8-9): a read may hold part of a
     * fragment, or several of them. Feed bytes with [append], take PDUs with [next] (null = need more data).
     */
    class PduReader {
        private var buf = ByteArray(0)

        fun append(bytes: ByteArray) {
            buf += bytes
        }

        fun next(): ByteArray? {
            if (buf.size < HEADER_SIZE) return null
            val fragLen = view(buf).getShort(8).toInt() and 0xFFFF
            if (fragLen < HEADER_SIZE || fragLen > MAX_PDU) throw IOException("Invalid RPC fragment length")
            if (buf.size < fragLen) return null
            val pdu = buf.copyOfRange(0, fragLen)
            buf = buf.copyOfRange(fragLen, buf.size)
            return pdu
        }
    }

    private class Reader(val b: ByteBuffer) {
        fun u32(): Long {
            if (b.remaining() < 4) throw IOException("Truncated share list")
            return b.getInt().toLong() and 0xFFFFFFFFL
        }

        fun align() {
            val p = (b.position() + 3) and 3.inv()
            if (p > b.limit()) throw IOException("Truncated share list")
            b.position(p)
        }

        /** NDR conformant and varying string: max, offset, actual, then UTF-16LE chars, padded to 4. */
        fun string(): String {
            u32() // max count
            val offset = u32()
            val actual = u32()
            if (offset > MAX_STRING_CHARS || actual > MAX_STRING_CHARS || actual > b.remaining() / 2) {
                throw IOException("Invalid share string")
            }
            val sb = StringBuilder()
            repeat(actual.toInt()) { sb.append(b.getChar()) }
            align()
            return sb.toString().trimEnd('\u0000')
        }
    }

    /** Parses the reassembled stub of a NetrShareEnum level 1 response. */
    fun parseShareEnum(bytes: ByteArray): List<RawShare> {
        val r = Reader(view(bytes))
        if (r.u32() != 1L) throw IOException("Unexpected info level")
        if (r.u32() != 1L) throw IOException("Unexpected info union")
        val containerPtr = r.u32()
        if (containerPtr == 0L) {
            return finish(r, emptyList())
        }
        val count = r.u32()
        val arrayPtr = r.u32()
        if (count > MAX_ENTRIES) throw IOException("Too many shares")
        if (arrayPtr == 0L) return finish(r, emptyList())
        // With a non-null array pointer the max count is always sent, even for 0 entries.
        val max = r.u32()
        if (max < count || max > MAX_ENTRIES) throw IOException("Invalid share array")
        if (count == 0L) return finish(r, emptyList())
        val fixed = ArrayList<Triple<Long, Long, Long>>()
        repeat(count.toInt()) { fixed.add(Triple(r.u32(), r.u32(), r.u32())) }
        val shares = fixed.map { (namePtr, type, remarkPtr) ->
            val name = if (namePtr != 0L) r.string() else ""
            val remark = if (remarkPtr != 0L) r.string() else ""
            RawShare(name, type, remark)
        }
        return finish(r, shares)
    }

    private fun finish(r: Reader, shares: List<RawShare>): List<RawShare> {
        r.u32() // TotalEntries
        val resumePtr = r.u32()
        if (resumePtr != 0L) r.u32()
        val werr = r.u32()
        if (werr != 0L) throw IOException("NetrShareEnum failed (0x${werr.toString(16)})")
        return shares
    }
}
