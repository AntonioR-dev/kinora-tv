package it.homecinema.tv.data.smb

import it.homecinema.tv.data.smb.MdnsMessage.Record
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MdnsMessageTest {
    private val id = 0x1234
    private val service = listOf("_smb", "_tcp", "local")
    private val instance = listOf("MEDIA-SERVER") + service
    private val host = listOf("media-server", "local")

    private fun parse(data: ByteArray) = MdnsMessage.parse(data, data.size, id)

    @Test
    fun `builds the query bytes`() {
        val expected = byteArrayOf(0x12, 0x34, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0) +
            byteArrayOf(4) + "_smb".toByteArray() + byteArrayOf(4) + "_tcp".toByteArray() +
            byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0, 0, 12, 0x80.toByte(), 1)
        assertArrayEquals(expected, MdnsMessage.query(id, service, MdnsMessage.TYPE_PTR))
        assertNull(MdnsMessage.query(id, listOf("a".repeat(64)), 1))
        assertNull(MdnsMessage.query(id, listOf(""), 1))
        assertNull(MdnsMessage.query(id, List(5) { "a".repeat(63) }, 1))
    }

    @Test
    fun `reads an Avahi-like response from all sections`() {
        val response = DnsBytes(id)
            .question(service, MdnsMessage.TYPE_PTR)
            .pointer(service, instance)
            .additional()
            .service(instance, 445, host)
            .record(host, 28, ByteArray(16))
            .address(host, "192.168.1.20")
            .bytes()
        assertEquals(
            listOf(
                Record.Pointer(service, instance),
                Record.Service(instance, 445, host),
                Record.Address(host, "192.168.1.20"),
            ),
            parse(response),
        )
    }

    @Test
    fun `follows compression pointers and keeps dots inside a label`() {
        val dotted = listOf("Mr. Rossi's PC") + service
        // The question's name is at offset 12; "local" starts 10 bytes into it.
        val response = DnsBytes(id)
            .question(service, MdnsMessage.TYPE_PTR)
            .raw(byteArrayOf(0xC0.toByte(), 12), MdnsMessage.TYPE_PTR, byteArrayOf(14) +
                "Mr. Rossi's PC".toByteArray() + byteArrayOf(0xC0.toByte(), 12))
            .raw(byteArrayOf(2, 'p'.code.toByte(), 'c'.code.toByte(), 0xC0.toByte(), 22), MdnsMessage.TYPE_A,
                byteArrayOf(10, 0, 0, 5))
            .bytes()
        assertEquals(
            listOf(Record.Pointer(service, dotted), Record.Address(listOf("pc", "local"), "10.0.0.5")),
            parse(response),
        )
    }

    @Test
    fun `stops at pointer loops and forward pointers`() {
        for (target in listOf(12, 14, 200)) {
            val name = byteArrayOf(0xC0.toByte(), target.toByte())
            assertEquals(emptyList<Record>(), parse(DnsBytes(id).raw(name, 1, ByteArray(4)).bytes()))
        }
        // A label followed by a pointer back to itself.
        val loop = byteArrayOf(1, 'a'.code.toByte(), 0xC0.toByte(), 12)
        assertEquals(emptyList<Record>(), parse(DnsBytes(id).raw(loop, 1, ByteArray(4)).bytes()))
    }

    @Test
    fun `never throws on a truncated message`() {
        val full = DnsBytes(id).question(service, 12).pointer(service, instance)
            .service(instance, 445, host).address(host, "192.168.1.20").bytes()
        for (length in 0..full.size) {
            MdnsMessage.parse(full, length, id)
            MdnsMessage.parse(full.copyOf(length), length, id)
        }
        assertEquals(2, MdnsMessage.parse(full, full.size - 1, id)?.size)
        assertEquals(3, MdnsMessage.parse(full, 10_000, id)?.size)
    }

    @Test
    fun `rejects other ids and anything that is not a successful response`() {
        fun response(responseId: Int = id, flags: Int = 0x8400) =
            DnsBytes(responseId, flags).address(host, "192.168.1.20").bytes()
        assertEquals(1, parse(response())?.size)
        assertNull(parse(response(responseId = 1)))
        assertNull(parse(response(flags = 0)))
        assertNull(parse(response(flags = 0x8403)))
        assertNull(parse(response(flags = 0xA800)))
    }

    @Test
    fun `leaves out withdrawn records, other classes and wrong sizes`() {
        val response = DnsBytes(id)
            .address(host, "192.168.1.20", ttl = 0)
            .record(host, MdnsMessage.TYPE_A, ByteArray(4), recordClass = 3)
            .record(host, MdnsMessage.TYPE_A, ByteArray(5))
            .record(instance, MdnsMessage.TYPE_SRV, ByteArray(4))
            .address(host, "192.168.1.21", recordClass = 0x8001)
            .bytes()
        assertEquals(listOf(Record.Address(host, "192.168.1.21")), parse(response))
        assertTrue(parse(DnsBytes(id).bytes())!!.isEmpty())
    }
}
