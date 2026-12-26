package it.homecinema.tv.data.smb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

class NetBiosNameTest {
    private val id = 0xBEEF

    private class Entry(val name: String, val suffix: Int, val flags: Int = UNIQUE)

    private fun ByteArrayOutputStream.word(value: Int) {
        write(value shr 8)
        write(value)
    }

    /** A node status response laid out as in RFC 1002 4.2.18. */
    private fun response(
        entries: List<Entry>,
        id: Int = this.id,
        flags: Int = 0x8400,
        type: Int = 0x21,
        clazz: Int = 1,
        compressed: Boolean = false,
        count: Int = entries.size,
        rdLength: Int? = null,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.word(id)
        out.word(flags)
        out.word(0) // QDCOUNT
        out.word(1) // ANCOUNT
        out.word(0)
        out.word(0)
        if (compressed) {
            out.word(0xC00C)
        } else {
            out.write(NetBiosName.request(0), 12, 34)
        }
        out.word(type)
        out.word(clazz)
        out.word(0)
        out.word(0) // TTL
        out.word(rdLength ?: (1 + 18 * entries.size + 46))
        out.write(count)
        for (entry in entries) {
            out.write(entry.name.padEnd(15, ' ').toByteArray(Charsets.ISO_8859_1))
            out.write(entry.suffix)
            out.word(entry.flags)
        }
        out.write(ByteArray(46)) // statistics
        return out.toByteArray()
    }

    private fun parse(data: ByteArray) = NetBiosName.parse(data, data.size, id)

    private val windows = listOf(
        Entry("DESKTOP-TEST", 0x00),
        Entry("WORKGROUP", 0x00, GROUP),
        Entry("DESKTOP-TEST", 0x20),
        Entry("WORKGROUP", 0x1E, GROUP),
    )

    private val samba = listOf(
        Entry("LINUXBOX", 0x00),
        Entry("LINUXBOX", 0x03),
        Entry("LINUXBOX", 0x20),
        Entry("\u0001\u0002__MSBROWSE__\u0002", 0x01, GROUP),
        Entry("WORKGROUP", 0x00, GROUP),
    )

    @Test
    fun `builds the node status request`() {
        val expected = byteArrayOf(0x12, 0x34, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0x20) +
            ("CK" + "A".repeat(30)).toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0, 0, 0x21, 0, 1)
        assertEquals(50, expected.size)
        assertArrayEquals(expected, NetBiosName.request(0x1234))
    }

    @Test
    fun `reads Windows and Samba responses`() {
        assertEquals("DESKTOP-TEST", parse(response(windows)))
        assertEquals("LINUXBOX", parse(response(samba)))
        assertEquals("LINUXBOX", parse(response(samba, compressed = true)))
    }

    @Test
    fun `prefers the server name, then the workstation name`() {
        assertEquals("SERVER", parse(response(listOf(Entry("STATION", 0x00), Entry("SERVER", 0x20)))))
        assertEquals("STATION", parse(response(listOf(Entry("OTHER", 0x03), Entry("STATION", 0x00)))))
        assertEquals("PADDED", parse(response(listOf(Entry("PADDED\u0000\u0000", 0x20)))))
    }

    @Test
    fun `rejects what is not a usable answer`() {
        val names = listOf(Entry("NAS", 0x20))
        val rejected = mapOf(
            "groups only" to response(listOf(Entry("WORKGROUP", 0x00, GROUP))),
            "conflict" to response(listOf(Entry("NAS", 0x20, UNIQUE or 0x0800))),
            "released" to response(listOf(Entry("NAS", 0x20, UNIQUE or 0x1000))),
            "wrong id" to response(names, id = 1),
            "wrong type" to response(names, type = 0x20),
            "wrong class" to response(names, clazz = 2),
            "error code" to response(names, flags = 0x8403),
            "request" to NetBiosName.request(id),
            "non ASCII" to response(listOf(Entry("CAF\u00C9", 0x20))),
            "control character" to response(listOf(Entry("A\u0001B", 0x20))),
        )
        rejected.forEach { (case, data) -> assertNull(case, parse(data)) }
    }

    @Test
    fun `never reads past the announced or received sizes`() {
        val names = listOf(Entry("NAS", 0x20))
        assertEquals("NAS", parse(response(names, count = 255, rdLength = 0xFFFF)))
        assertNull(parse(response(names, rdLength = 10)))
        assertNull(parse(response(names, rdLength = 0)))
        assertNull(NetBiosName.parse(response(names), 10_000, 1))
        val full = response(windows)
        for (length in 0..full.size) {
            NetBiosName.parse(full, length, id)
            NetBiosName.parse(full.copyOf(length), length, id)
        }
        assertNull(NetBiosName.parse(full, 60, id))
    }

    /** Answers the first request with the packets that [replies] builds from its id. */
    private fun query(timeoutMs: Int = 2000, replies: (Int) -> List<ByteArray>): String? {
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { server ->
            val responder = thread {
                runCatching {
                    val request = DatagramPacket(ByteArray(100), 100)
                    server.receive(request)
                    val data = request.data
                    val requestId = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                    for (reply in replies(requestId)) {
                        server.send(DatagramPacket(reply, reply.size, request.socketAddress))
                    }
                }
            }
            val name = NetBiosName.query("127.0.0.1", server.localPort, timeoutMs, attempts = 2)
            server.close()
            responder.join()
            return name
        }
    }

    @Test
    fun `asks over UDP`() {
        assertEquals("LINUXBOX", query { listOf(response(samba, id = it)) })
    }

    @Test
    fun `ignores a wrong answer and takes the right one`() {
        assertEquals("LINUXBOX", query { listOf(response(windows, id = it xor 1), response(samba, id = it)) })
    }

    @Test
    fun `gives up when nothing answers`() {
        assertNull(query(timeoutMs = 100) { emptyList() })
    }

    private companion object {
        const val UNIQUE = 0x0400
        const val GROUP = 0x8400
    }
}
