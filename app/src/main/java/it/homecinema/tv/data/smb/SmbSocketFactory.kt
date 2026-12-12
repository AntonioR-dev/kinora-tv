package it.homecinema.tv.data.smb

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * Socket for smbj with two defenses against dead connections (PC or stick asleep), which would otherwise
 * keep accesses stuck until the system gives up, even 15 minutes later:
 * - TCP_USER_TIMEOUT: the system closes the connection if sent data stays unacknowledged;
 * - [lastSocket]: whoever opens the connection keeps its socket and can close it from outside, without
 *   going through smbj's locks.
 */
internal class SmbSocketFactory(
    private val connectTimeoutMs: Int,
    private val userTimeoutMs: Int,
    private val applyUserTimeout: (Socket, Int) -> Unit = ::setUserTimeout,
) : SocketFactory() {

    @Volatile
    private var last: Socket? = null

    /** The last socket created; closing it immediately unblocks whoever is reading or writing. */
    fun lastSocket(): Socket? = last

    override fun createSocket(): Socket = Socket()

    /** This is the only form smbj uses. */
    override fun createSocket(host: String, port: Int): Socket {
        val socket = Socket()
        try {
            socket.keepAlive = true
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
        // If the system does not allow it we carry on anyway: SmbManager's checks remain.
        runCatching { applyUserTimeout(socket, userTimeoutMs) }
            // runCatching: in JVM tests Log does not exist.
            .onFailure { runCatching { Log.w(PERF_TAG, "smb socket user_timeout=false ${it.javaClass.simpleName}") } }
        last = socket
        return socket
    }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        throw UnsupportedOperationException()

    override fun createSocket(host: InetAddress, port: Int): Socket = throw UnsupportedOperationException()

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        throw UnsupportedOperationException()

    private companion object {
        const val PERF_TAG = "FilmPerf"
    }
}

/** Linux option missing from OsConstants. */
private const val TCP_USER_TIMEOUT = 18

private fun setUserTimeout(socket: Socket, timeoutMs: Int) {
    // fromSocket duplicates the descriptor: closing the copy does not close the socket.
    ParcelFileDescriptor.fromSocket(socket).use {
        Os.setsockoptInt(it.fileDescriptor, OsConstants.IPPROTO_TCP, TCP_USER_TIMEOUT, timeoutMs)
    }
    Log.i("FilmPerf", "smb socket user_timeout=true")
}
