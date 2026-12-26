/*
 * Derived from TcpDiscovery of NOVA Video Player (aos-FileCoreLibrary, commit 78ca381).
 * Copyright 2017 Archos SA. Apache License 2.0: see NOTICE and docs/licenses/Apache-2.0.txt.
 * Modified in 2026: rewritten in Kotlin; each channel carries its own
 * address; interruptible wait that ends as soon as all of them have answered.
 */
package it.homecinema.tv.data.smb

import java.io.IOException
import java.net.InetSocketAddress
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel

/** Looks for computers that accept connections on the SMB port. It does not send credentials. */
object HostScanner {
    const val SMB_PORT = 445
    private const val POLL_MS = 100L

    /** The other 253 addresses of the same /24 network, only if it is a private network. */
    fun neighbours(ownAddress: String): List<String> {
        if (!isPrivateAddress(ownAddress)) return emptyList()
        val parts = ownAddress.split('.').map { it.toInt() }
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}."
        return (1..254).filter { it != parts[3] }.map { prefix + it }
    }

    /** Whether [address] is a dotted IPv4 address of a private network. */
    fun isPrivateAddress(address: String): Boolean {
        if (!isIpv4Literal(address)) return false
        val parts = address.split('.').map { it.toInt() }
        return parts[0] == 10 ||
            (parts[0] == 172 && parts[1] in 16..31) ||
            (parts[0] == 192 && parts[1] == 168)
    }

    /**
     * Tries to connect to [hosts] in parallel. Blocking: [onFound] is called
     * on the same thread; [isCancelled] allows stopping.
     */
    fun scan(
        hosts: List<String>,
        port: Int = SMB_PORT,
        timeoutMs: Long = 2500,
        isCancelled: () -> Boolean = { false },
        onFound: (String) -> Unit,
    ) {
        Selector.open().use { selector ->
            val channels = mutableListOf<SocketChannel>()
            try {
                var waiting = 0
                for (host in hosts) {
                    if (isCancelled()) return
                    try {
                        val channel = SocketChannel.open()
                        channels += channel
                        channel.configureBlocking(false)
                        if (channel.connect(InetSocketAddress(host, port))) {
                            onFound(host)
                            channel.close()
                        } else {
                            channel.register(selector, SelectionKey.OP_CONNECT, host)
                            waiting++
                        }
                    } catch (_: IOException) {
                        // Unreachable address: move on to the next one.
                    }
                }
                val deadline = System.nanoTime() + timeoutMs * 1_000_000
                while (waiting > 0 && !isCancelled() && System.nanoTime() < deadline) {
                    if (selector.select(POLL_MS) == 0) continue
                    val keys = selector.selectedKeys().iterator()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        keys.remove()
                        if (!key.isValid || !key.isConnectable) continue
                        val channel = key.channel() as SocketChannel
                        val connected = try {
                            channel.finishConnect()
                        } catch (_: IOException) {
                            false
                        }
                        key.cancel()
                        channel.close()
                        waiting--
                        if (connected) onFound(key.attachment() as String)
                    }
                }
            } finally {
                channels.forEach { runCatching { it.close() } }
            }
        }
    }
}
