package it.homecinema.tv.data.plex

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexDirectDnsTest {
    private fun name(ip: String) = "$ip.secrethash.plex.direct"

    private fun resolved(ip: String) = PlexDirectDns.lookup(name(ip)).single().address

    private fun bytes(literal: String) = InetAddress.getByName(literal).address

    @Test fun ipv4NamesGiveTheAddressInThem() {
        for (ip in listOf("10-0-0-1", "172-16-0-1", "172-31-255-254", "192-168-1-20", "169-254-3-4")) {
            assertArrayEquals(ip, bytes(ip.replace('-', '.')), resolved(ip))
        }
        assertEquals(name("192-168-1-20"), PlexDirectDns.lookup(name("192-168-1-20")).single().hostName)
    }

    @Test fun ipv6NamesGiveTheAddressInThem() {
        for (ip in listOf("fd00--1", "fc12-3456-0-0-0-0-0-9", "fe80--a1b2-c3d4", "FD00-1-2-3-4-5-6-7", "fd00--")) {
            assertArrayEquals(ip, bytes(ip.replace('-', ':')), resolved(ip))
        }
    }

    @Test fun addressesThatAreNotPrivateAreRefused() {
        val public = listOf(
            "8-8-8-8", "172-32-0-1", "100-64-0-1", "127-0-0-1", "0-0-0-0", "224-0-0-1", "255-255-255-255",
            "2001-db8--1", "--1", "ff02--1", "fec0--1", "--ffff-808-808",
        )
        for (ip in public) assertNull(ip, plexDirectAddress(name(ip)))
    }

    @Test fun malformedNamesAreRefused() {
        val bad = listOf(
            name("192-168-1"), name("192-168-1-20-5"), name("192-168-1-256"), name("192-168-01-20"),
            name("192-168-1-a"), name("-192-168-1-20"), name("fd00--1--2"), name("fd00---1"), name("fd00-1"),
            name("fd000--1"), name("fd00-0-0-0-0-0-0-0-1"), name("fd00-0-0-0--0-0-0-1"), name("localhost"), name(""),
            "192-168-1-20.plex.direct", "192-168-1-20..plex.direct", "a.192-168-1-20.secrethash.plex.direct",
            "192-168-1-20.secrethash.plex.direct.evil.example", "192-168-1-20.secrethash.evil.direct",
            "192.168.1.20", "clients.plex.tv",
        )
        for (host in bad) assertNull(host, plexDirectAddress(host))
    }

    @Test fun refusalNamesNoHost() {
        val error = runCatching { PlexDirectDns.lookup(name("8-8-8-8")) }.exceptionOrNull()!!
        assertTrue(error is UnknownHostException)
        assertNoSecret(error)
    }

    @Test fun onlyUrlsOfPrivateAddressesAreUsable() {
        assertTrue("https://${name("fd00--1")}:32400".toHttpUrl().isPlexDirect())
        assertTrue(!"https://${name("8-8-8-8")}:32400".toHttpUrl().isPlexDirect())
    }
}
