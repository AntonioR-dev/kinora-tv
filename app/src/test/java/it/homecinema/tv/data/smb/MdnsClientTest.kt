package it.homecinema.tv.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.concurrent.thread

class MdnsClientTest {
    private val service = listOf("_smb", "_tcp", "local")
    private val instance = listOf("MEDIA-SERVER") + service
    private val host = listOf("media-server", "local")
    private val own = "192.168.1.7"
    private val loopback = InetAddress.getByName("127.0.0.1")

    /** Runs a search against a UDP responder that builds its reply from each query's id and question type. */
    private fun search(reply: (id: Int, type: Int) -> ByteArray?): List<Announced> {
        val found = mutableListOf<Announced>()
        DatagramSocket(0, loopback).use { server ->
            val responder = thread {
                runCatching {
                    while (true) {
                        val query = DatagramPacket(ByteArray(600), 600)
                        server.receive(query)
                        val data = query.data
                        val id = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                        // The type is in the four last bytes, before the class.
                        val type = data[query.length - 3].toInt() and 0xFF
                        reply(id, type)?.let { server.send(DatagramPacket(it, it.size, query.socketAddress)) }
                    }
                }
            }
            DatagramSocket(0, loopback).use { client ->
                MdnsClient.search(client, InetSocketAddress(loopback, server.localPort), own, 600) { found += it }
            }
            server.close()
            responder.join()
        }
        return found
    }

    @Test
    fun `takes a complete answer once, with the IPv4 address`() {
        val found = search { id, _ ->
            DnsBytes(id).pointer(service, instance).additional().service(instance, 445, host)
                .record(host, 28, ByteArray(16)).address(host, "192.168.1.20").bytes()
        }
        assertEquals(listOf(Announced("192.168.1.20", "MEDIA-SERVER")), found)
    }

    @Test
    fun `asks for the missing service and address`() {
        val found = search { id, type ->
            val response = DnsBytes(id)
            when (type) {
                MdnsMessage.TYPE_PTR -> response.pointer(service, instance)
                MdnsMessage.TYPE_SRV -> response.service(instance, 445, host).record(host, 28, ByteArray(16))
                else -> response.address(host, "192.168.1.20")
            }.bytes()
        }
        assertEquals(listOf(Announced("192.168.1.20", "MEDIA-SERVER")), found)
    }

    @Test
    fun `ignores other ports and addresses that cannot be trusted`() {
        fun answer(port: Int, address: String) = search { id, _ ->
            DnsBytes(id).pointer(service, instance).service(instance, port, host).address(host, address).bytes()
        }
        assertTrue(answer(139, "192.168.1.20").isEmpty())
        assertTrue(answer(445, own).isEmpty())
        assertTrue(answer(445, "8.8.8.8").isEmpty())
        // Private, but neither the sender's nor on this network.
        assertTrue(answer(445, "10.0.0.20").isEmpty())
    }

    @Test
    fun `ends when nothing answers`() {
        assertTrue(search { _, _ -> null }.isEmpty())
    }

    @Test
    fun `ends as soon as the socket is closed`() {
        DatagramSocket(0, loopback).use { server ->
            val client = DatagramSocket(0, loopback)
            val search = thread {
                MdnsClient.search(client, InetSocketAddress(loopback, server.localPort), own, 60_000) {}
            }
            Thread.sleep(100)
            client.close()
            search.join(2_000)
            assertTrue(!search.isAlive)
        }
    }
}
