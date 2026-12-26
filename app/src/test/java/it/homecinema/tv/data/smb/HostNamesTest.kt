package it.homecinema.tv.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class HostNamesTest {
    private val address = "192.168.1.10"

    private fun clean(raw: String?) = cleanHostName(raw, address)

    @Test
    fun `cleans spaces, invisible characters and the trailing dot`() {
        assertEquals("Living room NAS", clean("  Living\t\r\n room\u00A0NAS  "))
        assertEquals("nas", clean("n\u0000a\u0007s\u007F"))
        assertEquals("evilexe.nas", clean("evil\u202Eexe\u200B.\u2066nas\uFEFF"))
        assertEquals("ab", clean("a\uD800b\uDC00"))
        assertEquals("nas.home", clean("nas.home."))
        assertEquals("nas", clean("nas ."))
    }

    @Test
    fun `rejects blank names and addresses`() {
        for (raw in listOf(null, "", "   ", ".", "\u200B", address, "10.0.0.1", "10.0.0.1.")) {
            assertNull(raw, clean(raw))
        }
        assertEquals("10.1", clean("10.1"))
    }

    @Test
    fun `caps the name at 63 code points without splitting a pair`() {
        assertEquals("a".repeat(63), clean("a".repeat(100)))
        val emoji = "\uD83C\uDFAC"
        assertEquals("a".repeat(62) + emoji, clean("a".repeat(62) + emoji + "b"))
        assertEquals("a".repeat(63), clean("a".repeat(63) + emoji))
        assertEquals("a".repeat(62), clean("a".repeat(62) + " b"))
    }

    @Test
    fun `recognises strict IPv4 literals`() {
        assertEquals(true, isIpv4Literal("192.168.0.255"))
        for (text in listOf("10.1", "1.2.3.256", "1.2.3.", "1.2.3.-1", "nas", "")) {
            assertEquals(text, false, isIpv4Literal(text))
        }
    }

    @Test
    fun `a name is replaced only by a higher origin`() {
        for (old in NameOrigin.entries) {
            for (new in NameOrigin.entries) {
                val first = HostName("first", old)
                val second = HostName("second", new)
                val expected = if (new.ordinal > old.ordinal) second else first
                assertEquals("$old then $new", expected, mergeName(first, second))
            }
        }
        val name = HostName("nas", NameOrigin.DNS)
        assertEquals(name, mergeName(null, name))
        assertEquals(name, mergeName(name, null))
    }

    @Test
    fun `updates in place and appends only what mDNS announces`() {
        val dns = HostName("old-windows-name", NameOrigin.DNS)
        val mdns = HostName("linux", NameOrigin.MDNS)
        val hosts = mutableListOf(FoundHost("192.168.1.2", null), FoundHost("192.168.1.90", null))

        hosts.offer("192.168.1.2", dns, mayAdd = false)
        hosts.offer("192.168.1.5", dns, mayAdd = false)
        hosts.offer("192.168.1.5", HostName("x", NameOrigin.NETBIOS), mayAdd = false)
        assertEquals(listOf("192.168.1.2", "192.168.1.90"), hosts.map { it.address })

        hosts.offer("192.168.1.3", mdns, mayAdd = true)
        hosts.offer("192.168.1.3", mdns, mayAdd = true)
        hosts.offer("192.168.1.2", mdns, mayAdd = true)
        hosts.offer("192.168.1.2", dns, mayAdd = true)
        assertEquals(
            listOf(FoundHost("192.168.1.2", mdns), FoundHost("192.168.1.90", null), FoundHost("192.168.1.3", mdns)),
            hosts,
        )
    }

    @Test
    fun `accepts only private SMB announcements from other computers`() {
        fun accept(host: String, port: Int = 445) =
            acceptAnnounced(InetAddress.getByName(host), port, "192.168.1.7")

        assertEquals("192.168.1.10", accept("192.168.1.10"))
        assertNull(accept("8.8.8.8"))
        assertNull(accept("fe80::1"))
        assertNull(accept("127.0.0.1"))
        assertNull(accept("192.168.1.7"))
        assertNull(accept("192.168.1.10", 139))
    }

    @Test
    fun `recent names follow the same ranking`() {
        RecentHostNames.clear()
        RecentHostNames.put(address, HostName("netbios", NameOrigin.NETBIOS))
        RecentHostNames.put(address, HostName("dns", NameOrigin.DNS))
        assertEquals("netbios", RecentHostNames[address]?.text)
        RecentHostNames.put(address, HostName("mdns", NameOrigin.MDNS))
        assertEquals("mdns", RecentHostNames[address]?.text)
        RecentHostNames.clear()
        assertNull(RecentHostNames[address])
    }
}
