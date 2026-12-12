package it.homecinema.tv.data.smb

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class SmbSocketFactoryTest {
    @Test
    fun `closing the socket unblocks a writer stuck on a peer that never reads`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val factory = SmbSocketFactory(2_000, 15_000, applyUserTimeout = { _, _ -> })
            val socket = factory.createSocket(server.inetAddress.hostAddress!!, server.localPort)
            server.accept().use {
                val failure = AtomicReference<IOException>()
                val writer = thread(isDaemon = true) {
                    val block = ByteArray(64 * 1024)
                    try {
                        while (true) socket.getOutputStream().write(block)
                    } catch (e: IOException) {
                        failure.set(e)
                    }
                }
                writer.join(500)
                assertTrue("the writer must be stuck", writer.isAlive)
                factory.lastSocket()!!.close()
                writer.join(2_000)
                assertTrue(!writer.isAlive)
                assertNotNull(failure.get())
                assertTrue(socket.isClosed)
            }
        }
    }

    @Test
    fun `a socket option failure does not stop the connection`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val factory = SmbSocketFactory(2_000, 15_000, applyUserTimeout = { _, _ -> error("not allowed") })
            factory.createSocket(server.inetAddress.hostAddress!!, server.localPort).use {
                assertTrue(it.isConnected && it.keepAlive)
            }
        }
    }
}
