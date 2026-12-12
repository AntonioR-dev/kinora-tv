package it.homecinema.tv.data.smb

import android.os.SystemClock
import android.util.Log
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

data class SmbEntry(val name: String, val path: String, val isFolder: Boolean, val size: Long, val modifiedMs: Long = 0L)

class GuestSessionException : IOException("The server opened a guest session")

/** When to repeat a request with a new connection. */
internal object SmbRetryPolicy {
    // Server responses indicating an expired or closed session (for example due to inactivity).
    private val staleSession = setOf(
        NtStatus.STATUS_USER_SESSION_DELETED,
        NtStatus.STATUS_NETWORK_SESSION_EXPIRED,
        NtStatus.STATUS_NETWORK_NAME_DELETED,
        NtStatus.STATUS_CONNECTION_DISCONNECTED,
        NtStatus.STATUS_CONNECTION_RESET,
    )

    /**
     * Retry only if the connection was already in use and broke. A failed
     * login is never retried: too many attempts lock the Windows account.
     */
    fun shouldRetry(error: Throwable, connectionWasReused: Boolean): Boolean = when {
        !connectionWasReused -> false
        wasInterrupted(error) -> false
        error is GuestSessionException -> false
        error is SMBApiException -> error.status in staleSession
        else -> true
    }

    /**
     * During the scan the connection is thrown away only if it does not respond (transport error or timeout):
     * a response from the server (folder denied, login failed) shows that it is alive.
     */
    fun shouldAbortAfterScanError(error: Throwable): Boolean {
        if (wasInterrupted(error)) return false
        val causes = causesOf(error)
        if (causes.any { it is SMBApiException || it is GuestSessionException }) return false
        return causes.any { it is TransportException || it is TimeoutException }
    }

    /**
     * Request cancelled by whoever was waiting for it (the player interrupts loading on every seek and when
     * it stops): the connection is healthy and must not be rebuilt.
     */
    private fun wasInterrupted(error: Throwable): Boolean =
        // SocketTimeoutException derives from InterruptedIOException but it is a timeout, not a cancellation.
        causesOf(error).any { it is InterruptedException || (it is InterruptedIOException && it !is SocketTimeoutException) }

    private fun causesOf(error: Throwable): List<Throwable> = generateSequence(error) { it.cause }.take(8).toList()

    /** After a long idle period the connection may be dead without anyone having noticed. */
    const val IDLE_RECONNECT_MS = 2 * 60_000L

    /** With an open file it is left alone: a dead connection is handled by the socket's maximum timeout. */
    fun shouldReconnectIdle(idleMs: Long, openFiles: Int): Boolean = openFiles == 0 && idleMs > IDLE_RECONNECT_MS
}

/**
 * A single shared, reused session: the player opens the same file several times
 * and must not log in again every time. Call only off the main thread.
 */
object SmbManager {
    const val MAX_READ_SIZE = 4 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 6_000

    // Data sent without acknowledgement for this long: the connection is lost.
    private const val USER_TIMEOUT_MS = 15_000
    private const val PERF_TAG = "FilmPerf"

    private val socketFactory = SmbSocketFactory(CONNECT_TIMEOUT_MS, USER_TIMEOUT_MS)
    private val openFiles = AtomicInteger()

    // elapsedRealtime also counts the time the stick spends suspended.
    @Volatile
    private var lastOkMs = 0L

    private val client by lazy {
        SMBClient(
            SmbConfig.builder()
                .withReadBufferSize(MAX_READ_SIZE)
                // Signing stays enabled; only who computes it changes.
                .withSecurityProvider(PlatformSigningProvider())
                .withSocketFactory(socketFactory)
                .withTimeout(20, TimeUnit.SECONDS)
                .build(),
        )
    }

    private class Active(val server: SmbServer, val connection: Connection, val share: DiskShare, val socket: Socket?)

    @Volatile
    private var active: Active? = null

    @Synchronized
    fun share(server: SmbServer): DiskShare {
        active?.let {
            if (it.server.sameAs(server) && it.connection.isConnected && it.share.isConnected) {
                val idleMs = SystemClock.elapsedRealtime() - lastOkMs
                if (!SmbRetryPolicy.shouldReconnectIdle(idleMs, openFiles.get())) return it.share
                Log.i(PERF_TAG, "smb reconnect idle_s=${idleMs / 1000}")
            }
        }
        reset()
        val connectStart = SystemClock.elapsedRealtime()
        // With the PC off or asleep smbj would wait for minutes: here it fails within a few seconds.
        Socket().use { it.connect(InetSocketAddress(server.host, HostScanner.SMB_PORT), CONNECT_TIMEOUT_MS) }
        val connection = client.connect(server.host)
        // Taken here, inside the lock: only share() opens connections.
        val socket = socketFactory.lastSocket()
        try {
            val session = connection.authenticate(
                AuthenticationContext(server.username, server.password.toCharArray(), server.domain),
            )
            // The app does not use guest access, even if the server grants it.
            if (session.isGuest || session.isAnonymous) throw GuestSessionException()
            val share = session.connectShare(server.share) as? DiskShare
                ?: throw IOException("The share is not a disk share")
            active = Active(server, connection, share, socket)
            noteActivity()
            Log.i(PERF_TAG, "smb connect ms=${SystemClock.elapsedRealtime() - connectStart}")
            return share
        } catch (e: Exception) {
            runCatching { connection.close(true) }
            throw e
        }
    }

    @Synchronized
    fun reset() {
        active?.let {
            // Socket first: smbj's close would wait for whoever is stuck writing.
            runCatching { it.socket?.close() }
            runCatching { it.connection.close(true) }
        }
        active = null
    }

    /**
     * Closes the socket immediately, without taking locks: it unblocks whoever is waiting on a dead connection.
     * Whoever comes next finds it closed and reconnects. Only if [failed] is still the session in use
     * (not one just rebuilt) and no file is open: for open files the socket's maximum timeout takes care of it, and
     * a folder that is slow to respond must not stop the movie.
     */
    private fun abortIfCurrent(failed: DiskShare?) {
        val current = active ?: return
        if (current.share !== failed || openFiles.get() > 0) return
        Log.i(PERF_TAG, "smb abort reason=scan")
        runCatching { current.socket?.close() }
    }

    /** The server has just responded (successful request or read). */
    internal fun noteActivity() {
        lastOkMs = SystemClock.elapsedRealtime()
    }

    internal fun fileOpened() {
        openFiles.incrementAndGet()
    }

    internal fun fileClosed() {
        openFiles.decrementAndGet()
    }

    /** Retries once, with a new connection, only if one already in use has broken. */
    private fun <T> withShare(server: SmbServer, block: (DiskShare) -> T): T {
        val previous = synchronized(this) { active?.share }
        val share = share(server)
        return try {
            block(share).also { noteActivity() }
        } catch (e: Exception) {
            val interrupted = Thread.currentThread().isInterrupted
            if (interrupted || !SmbRetryPolicy.shouldRetry(e, connectionWasReused = share === previous)) throw e
            Log.i(PERF_TAG, "smb retry cause=${e.javaClass.simpleName}")
            reset()
            block(share(server)).also { noteActivity() }
        }
    }

    fun list(server: SmbServer, path: String): List<SmbEntry> =
        withShare(server) { share -> listEntries(share, path) }

    /**
     * Like list(), but for the library scan: no retries, and a scan error does not
     * close the session used by the player. If, however, the connection does not respond, the
     * socket is closed, so as not to leave it in use for whoever comes next.
     */
    fun listForScan(server: SmbServer, path: String): List<SmbEntry> {
        var used: DiskShare? = null
        return try {
            val share = share(server).also { used = it }
            listEntries(share, path).also { noteActivity() }
        } catch (e: Exception) {
            if (!Thread.currentThread().isInterrupted && SmbRetryPolicy.shouldAbortAfterScanError(e)) {
                abortIfCurrent(used)
            }
            throw e
        }
    }

    private fun listEntries(share: DiskShare, path: String): List<SmbEntry> =
        share.list(path).mapNotNull { info ->
            val name = info.fileName
            if (name.startsWith(".") || name.startsWith("$")) return@mapNotNull null
            val hidden = listOf(
                FileAttributes.FILE_ATTRIBUTE_HIDDEN,
                FileAttributes.FILE_ATTRIBUTE_SYSTEM,
            ).any { EnumWithValue.EnumUtils.isSet(info.fileAttributes, it) }
            if (hidden) return@mapNotNull null
            val isFolder = EnumWithValue.EnumUtils.isSet(
                info.fileAttributes,
                FileAttributes.FILE_ATTRIBUTE_DIRECTORY,
            )
            if (!isFolder && !SmbPaths.isVideo(name)) return@mapNotNull null
            SmbEntry(name, SmbPaths.join(path, name), isFolder, info.endOfFile, info.lastWriteTime.toEpochMillis())
        }.sortedWith(compareByDescending<SmbEntry> { it.isFolder }.thenBy { it.name.lowercase() })

    fun openFile(server: SmbServer, path: String): File = withShare(server) { share ->
        share.openFile(
            path,
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            null,
        )
    }
}
