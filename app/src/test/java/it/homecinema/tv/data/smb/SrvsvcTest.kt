package it.homecinema.tv.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SrvsvcTest {
    private fun le(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

    private fun ByteArrayOutputStream.u32(v: Long) {
        for (i in 0 until 4) write(((v shr (8 * i)) and 0xFF).toInt())
    }

    private fun ByteArrayOutputStream.ndrString(s: String) {
        val n = s.length + 1
        u32(n.toLong()); u32(0); u32(n.toLong())
        for (c in s + "\u0000") { write(c.code and 0xFF); write(c.code shr 8) }
        while (size() % 4 != 0) write(0)
    }

    /** Stub of a level 1 response. */
    private fun stub(shares: List<RawShare>, werr: Long = 0): ByteArray {
        val o = ByteArrayOutputStream()
        o.u32(1); o.u32(1); o.u32(0x20000)
        o.u32(shares.size.toLong()); o.u32(0x20004); o.u32(shares.size.toLong())
        shares.forEachIndexed { i, s ->
            o.u32(0x20008L + i * 8); o.u32(s.type); o.u32(0x2000CL + i * 8)
        }
        shares.forEach { o.ndrString(it.name); o.ndrString(it.remark) }
        o.u32(shares.size.toLong()); o.u32(0)
        o.u32(werr)
        return o.toByteArray()
    }

    private fun response(stub: ByteArray, flags: Int, callId: Int = 2): ByteArray {
        val len = 24 + stub.size
        val b = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
        b.put(5).put(0).put(2).put(flags.toByte()).put(0x10).put(0).put(0).put(0)
        b.putShort(len.toShort()).putShort(0).putInt(callId)
        b.putInt(stub.size).putShort(0).put(0).put(0).put(stub)
        return b.array()
    }

    private val sample = listOf(
        RawShare("Video", 0, "Film e serie, è “tutto”"),
        RawShare("IPC$", 0x80000003L, "IPC remoto"),
        RawShare("C$", 0x80000000L, "Condivisione predefinita"),
    )

    @Test
    fun `bind pdu has the golden header and one context`() {
        val p = Srvsvc.bindPdu(7)
        val b = le(p)
        assertEquals(72, p.size)
        assertEquals(5, p[0].toInt()); assertEquals(0, p[1].toInt())
        assertEquals(11, p[2].toInt()); assertEquals(0x03, p[3].toInt())
        assertEquals(0x10, p[4].toInt())
        assertEquals(72, b.getShort(8).toInt())
        assertEquals(0, b.getShort(10).toInt())
        assertEquals(7, b.getInt(12))
        assertEquals(4280, b.getShort(16).toInt() and 0xFFFF)
        assertEquals(1, p[24].toInt()) // one context item
        assertEquals(1, p[30].toInt()) // one transfer syntax
        // SRVSVC uuid, mixed endian
        val uuid = "c84f324b7016d30112785a47bf6ee188"
        assertEquals(uuid, p.copyOfRange(32, 48).joinToString("") { "%02x".format(it) })
        assertEquals(3, b.getShort(48).toInt())
        val ndr = "045d888aeb1cc9119fe808002b104860"
        assertEquals(ndr, p.copyOfRange(52, 68).joinToString("") { "%02x".format(it) })
        assertEquals(2, b.getInt(68))
    }

    @Test
    fun `share enum request is aligned and well formed`() {
        listOf("\\\\pc", "\\\\pc1", "\\\\192.168.1.20").forEach { name ->
            val p = Srvsvc.shareEnumPdu(9, name)
            val b = le(p)
            assertEquals(name, p.size, b.getShort(8).toInt())
            assertEquals(name, 0, p.size % 4)
            assertEquals(0, p[2].toInt())
            assertEquals(9, b.getInt(12))
            assertEquals(p.size - 24, b.getInt(16))
            assertEquals(15, b.getShort(22).toInt())
            assertEquals(0x20000, b.getInt(24))
            val chars = name.length + 1
            assertEquals(chars, b.getInt(28)); assertEquals(0, b.getInt(32)); assertEquals(chars, b.getInt(36))
            val end = 40 + ((chars * 2 + 3) and 3.inv())
            assertEquals(1, b.getInt(end)); assertEquals(1, b.getInt(end + 4))
            assertEquals(-1, b.getInt(end + 20))
            assertEquals(end + 32, p.size)
        }
    }

    @Test
    fun `parses a three share response with accents and odd names`() {
        val shares = Srvsvc.parseShareEnum(stub(sample))
        assertEquals(sample, shares)
    }

    @Test
    fun `reassembles two fragments`() {
        val s = stub(sample)
        val cut = 37
        val f1 = response(s.copyOfRange(0, cut), Srvsvc.PFC_FIRST_FRAG)
        val f2 = response(s.copyOfRange(cut, s.size), Srvsvc.PFC_LAST_FRAG)
        assertFalse(Srvsvc.isLastFragment(f1))
        assertTrue(Srvsvc.isLastFragment(f2))
        assertEquals(sample, Srvsvc.parseShareEnum(Srvsvc.reassemble(listOf(f1, f2))))
    }

    @Test
    fun `zero entries with a non null array pointer`() {
        assertEquals(emptyList<RawShare>(), Srvsvc.parseShareEnum(stub(emptyList())))
    }

    @Test
    fun `wrong call id fails`() {
        val f = response(stub(sample), Srvsvc.PFC_FIRST_FRAG or Srvsvc.PFC_LAST_FRAG, callId = 7)
        assertFails { Srvsvc.reassemble(listOf(f)) }
    }

    @Test
    fun `pdu reader cuts by fragment length`() {
        val s = stub(sample)
        val f1 = response(s.copyOfRange(0, 37), Srvsvc.PFC_FIRST_FRAG)
        val f2 = response(s.copyOfRange(37, s.size), Srvsvc.PFC_LAST_FRAG)
        val all = f1 + f2
        val reader = Srvsvc.PduReader()
        reader.append(all.copyOfRange(0, 10))
        assertEquals(null, reader.next())
        reader.append(all.copyOfRange(10, f1.size + 5))
        assertTrue(reader.next()!!.contentEquals(f1))
        assertEquals(null, reader.next())
        reader.append(all.copyOfRange(f1.size + 5, all.size))
        assertTrue(reader.next()!!.contentEquals(f2))
        assertEquals(null, reader.next())
    }

    @Test
    fun `missing last fragment fails`() {
        val f1 = response(stub(sample), Srvsvc.PFC_FIRST_FRAG)
        assertFails { Srvsvc.reassemble(listOf(f1)) }
    }

    @Test
    fun `non zero werror fails`() {
        assertFails { Srvsvc.parseShareEnum(stub(sample, werr = 5)) }
    }

    @Test
    fun `truncated and garbage input throws IOException only`() {
        val s = stub(sample)
        for (n in 0 until s.size) assertFails { Srvsvc.parseShareEnum(s.copyOfRange(0, n)) }
        val rnd = java.util.Random(1)
        repeat(300) {
            val g = ByteArray(rnd.nextInt(120)).also { rnd.nextBytes(it) }
            try { Srvsvc.parseShareEnum(g) } catch (_: IOException) {}
            try { Srvsvc.reassemble(listOf(g)) } catch (_: IOException) {}
            try { Srvsvc.parseBindAck(g) } catch (_: IOException) {}
        }
        assertFails { Srvsvc.reassemble(listOf(ByteArray(5))) }
    }

    @Test
    fun `bind ack accepted or rejected`() {
        fun ack(result: Int): ByteArray {
            val b = ByteBuffer.allocate(60).order(ByteOrder.LITTLE_ENDIAN)
            b.put(5).put(0).put(12).put(3).put(0x10).put(0).put(0).put(0)
            b.putShort(60).putShort(0).putInt(1)
            b.putShort(4280).putShort(4280).putInt(0x1234)
            b.putShort(8); b.put("\\PIPE\\srvsvc".substring(0, 7).toByteArray()); b.put(0) // addr, 8 bytes with NUL
            while (b.position() % 4 != 0) b.put(0)
            b.put(1).put(0).put(0).put(0)
            b.putShort(result.toShort()).putShort(0)
            return b.array()
        }
        Srvsvc.parseBindAck(ack(0))
        assertFails { Srvsvc.parseBindAck(ack(2)) }
        assertFails { Srvsvc.parseBindAck(ByteArray(10)) }
    }

    private fun assertFails(block: () -> Unit) {
        try { block(); fail("expected IOException") } catch (_: IOException) {}
    }
}
