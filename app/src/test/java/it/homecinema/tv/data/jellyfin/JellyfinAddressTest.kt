package it.homecinema.tv.data.jellyfin

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** All names and addresses are invented. */
class JellyfinAddressTest {
    private fun typed(input: String) = JellyfinAddress.typed(input).map { it.value }

    private fun ip(literal: String) = InetAddress.getByName(literal) // literals only: nothing is looked up

    @Test fun typedWithHttps() {
        assertEquals(listOf("https://media.example/"), typed("https://media.example"))
        assertEquals(listOf("https://media.example:8920/"), typed("HTTPS://media.example:8920"))
    }

    @Test fun typedWithHttp() {
        assertEquals(listOf("http://media.example/", "http://media.example:8096/"), typed("http://media.example"))
        assertEquals(listOf("http://media.example/"), typed("http://media.example:80"))
        assertEquals(listOf("http://media.example:9000/"), typed("Http://media.example:9000"))
    }

    @Test fun typedWithPortOnly() {
        assertEquals(listOf("https://10.0.0.5:9000/", "http://10.0.0.5:9000/"), typed("10.0.0.5:9000"))
        assertEquals(listOf("https://10.0.0.5/", "http://10.0.0.5:443/"), typed("10.0.0.5:443"))
    }

    @Test fun typedBare() {
        assertEquals(
            listOf("https://nas.example/", "https://nas.example:8920/", "http://nas.example:8096/"),
            typed("  nas.example "),
        )
    }

    @Test fun typedBareHomeIpAddressIsOnlyTheServersPlainPort() {
        assertEquals(listOf("http://10.0.0.5:8096/"), typed("  10.0.0.5 "))
        assertEquals(listOf("http://192.168.0.10:8096/jelly"), typed("192.168.0.10/jelly"))
        assertEquals(listOf("http://[fd00::5]:8096/"), typed("fd00::5"))
        assertEquals(listOf("http://[fd00::5]:8096/"), typed("[fd00::5]"))
        // An address that is not a home one, a typed scheme and a typed port are as before.
        assertEquals(3, typed("8.8.8.8").size)
        assertEquals(listOf("https://10.0.0.5/"), typed("https://10.0.0.5"))
    }

    @Test fun basePathIsKeptInEveryCandidate() {
        assertEquals(
            listOf("https://media.example/jelly", "https://media.example:8920/jelly", "http://media.example:8096/jelly"),
            typed("media.example/jelly/"),
        )
    }

    @Test fun ipv6WithAndWithoutBrackets() {
        assertEquals(listOf("http://[fd00::5]:8096/"), typed("http://[fd00::5]:8096"))
    }

    @Test fun unreadableTextGivesNothing() {
        listOf(
            "", "   ", "ftp://media.example", "http://user:pw@media.example", "user@media.example",
            "media.example?x=1", "http://media.example/#a", "media.example:", "media.example:0",
            "media.example:70000", "media.example:abc", "my server", "http://", "[fd00::5", "[fd00::5]x",
            "media.example\\path",
        ).forEach { assertEquals(it, emptyList<String>(), typed(it)) }
    }

    @Test fun savedValueIsReadBack() {
        for (address in JellyfinAddress.typed("media.example/jelly")) {
            assertEquals(address, JellyfinAddress.parse(address.value))
        }
        assertNull(JellyfinAddress.parse("media.example"))
    }

    @Test fun discoveredGivenAddressThenSender() {
        val found = JellyfinAddress.discovered("https://media.example/jelly", ip("192.168.1.20"))
        assertEquals(listOf("https://media.example/jelly", "http://192.168.1.20:8096/jelly"), found.map { it.value })
    }

    @Test fun discoveredAddressGetsNoOtherPort() {
        val found = JellyfinAddress.discovered("http://10.0.0.5", ip("10.0.0.5"))
        assertEquals(listOf("http://10.0.0.5/", "http://10.0.0.5:8096/"), found.map { it.value })
    }

    @Test fun discoveredUnusableAddressLeavesTheSender() {
        for (bad in listOf("", "media.example", "http://u@media.example", "ftp://x")) {
            val found = JellyfinAddress.discovered(bad, ip("192.168.1.20"))
            assertEquals(listOf("http://192.168.1.20:8096/"), found.map { it.value })
        }
    }

    @Test fun onlyHomeAddressesAreAllowed() {
        listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.200.3", "fc00::1", "fd12:3456::1", "::ffff:192.168.1.1")
            .forEach { assertTrue(it, isHomeAddress(ip(it))) }
        listOf(
            "8.8.8.8", "172.32.0.1", "172.15.0.1", "100.64.0.1", "127.0.0.1", "::1", "0.0.0.0", "169.254.1.1",
            "fe80::1", "fec0::1", "2001:db8::1", "::ffff:8.8.8.8",
        ).forEach { assertFalse(it, isHomeAddress(ip(it))) }
    }

    @Test fun literalsAreStrict() {
        listOf("134744072", "192.168.1", "010.0.0.1", "192.168.1.256", "192.168.1.1.", "3232235777").forEach {
            assertTrue(it, isAddressLiteral(it))
            assertNull(it, literalAddress(it))
        }
        assertEquals(ip("192.168.1.1"), literalAddress("192.168.1.1"))
        assertFalse(isAddressLiteral("media.example"))
        assertFalse(isAddressLiteral("0x8.example"))
    }

    private fun dns(vararg answers: String) = HomeDns(
        object : Dns {
            override fun lookup(hostname: String) = answers.map { ip(it) }
        },
    )

    @Test fun nameIsUsedOnlyIfEveryAnswerIsPrivate() {
        assertEquals(2, dns("192.168.1.2", "fd00::2").lookup("nas.example").size)
        for (answers in listOf(
            arrayOf("8.8.8.8"), arrayOf("192.168.1.2", "8.8.8.8"), arrayOf("2001:db8::1"),
            arrayOf("fd00::2", "2001:db8::1"),
        )) {
            assertThrows(NotHomeAddress::class.java) { dns(*answers).lookup("nas.example") }
        }
        assertThrows(UnknownHostException::class.java) { dns().lookup("nas.example") }
    }

    @Test fun textNeverShowsTheHost() {
        val address = JellyfinAddress.typed("secret-host.example").first()
        assertEquals("JellyfinAddress", address.toString())
    }
}
