package it.homecinema.tv.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class HostScannerTest {
    @Test
    fun `lists the other addresses of a private network`() {
        val hosts = HostScanner.neighbours("192.168.50.7")
        assertEquals(253, hosts.size)
        assertEquals("192.168.50.1", hosts.first())
        assertEquals("192.168.50.254", hosts.last())
        assertFalse("192.168.50.7" in hosts)
        assertTrue(HostScanner.neighbours("10.1.2.3").isNotEmpty())
        assertTrue(HostScanner.neighbours("172.31.0.9").isNotEmpty())
    }

    @Test
    fun `never scans public or invalid addresses`() {
        for (address in listOf("8.8.8.8", "172.32.0.1", "192.169.1.1", "300.1.1.1", "abc", "")) {
            assertTrue(address, HostScanner.neighbours(address).isEmpty())
        }
    }

    @Test
    fun `tells private addresses from the others`() {
        for (address in listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.1")) {
            assertTrue(address, HostScanner.isPrivateAddress(address))
        }
        val others = listOf("8.8.8.8", "127.0.0.1", "169.254.1.1", "172.15.0.1", "172.32.0.1", "192.169.1.1")
        val malformed = listOf("10.0.0", "10.0.0.256", "10.0.0.1.2", "10.0.0.1.abc", "10..0.0.1", "fe80::1", "nas", "")
        for (address in others + malformed) {
            assertFalse(address, HostScanner.isPrivateAddress(address))
        }
        for (address in malformed) {
            assertTrue(address, HostScanner.neighbours(address).isEmpty())
        }
    }

    @Test
    fun `reports an open port and ignores a closed one`() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val found = mutableListOf<String>()
        ServerSocket(0, 5, loopback).use { server ->
            HostScanner.scan(listOf("127.0.0.1"), server.localPort, 2000) { found += it }
        }
        assertEquals(listOf("127.0.0.1"), found)

        val closedPort = ServerSocket(0, 1, loopback).use { it.localPort }
        found.clear()
        HostScanner.scan(listOf("127.0.0.1"), closedPort, 500) { found += it }
        assertTrue(found.isEmpty())
    }

    @Test
    fun `stops when cancelled`() {
        val found = mutableListOf<String>()
        HostScanner.scan(listOf("127.0.0.1"), 1, 500, isCancelled = { true }) { found += it }
        assertTrue(found.isEmpty())
    }
}
