package it.homecinema.tv.data.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ImpersonationLevel
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.PipeShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.EnumSet

/**
 * Connection used only by the file explorer (choosing the library folder). It owns its own client, socket,
 * connection and session and never goes through [SmbManager]: opening it must not reset the session of the
 * player or of the library scan.
 *
 * Lifecycle: [open] once, then [listShares] / [listFolders] as needed, then [close]. Not thread-safe for
 * concurrent use of the same instance beyond what the methods synchronise; the explorer calls it one request at a
 * time. Names are used exactly as the server returns them (never normalized). Never logs host, user or password.
 */
class SmbBrowser : Closeable {
    private val socketFactory = SmbSocketFactory(CONNECT_TIMEOUT_MS, USER_TIMEOUT_MS)
    private val client: SMBClient by lazy { SmbManager.newSmbClient(socketFactory) }
    private val lock = Any()

    private var connection: Connection? = null
    private var session: Session? = null
    private var socket: Socket? = null
    private var host: String = ""
    private val shares = HashMap<String, DiskShare>()

    @Volatile
    private var closed = false

    /**
     * Connects and signs in with exactly ONE authentication attempt (a retry could lock the account), through the
     * same [SmbManager.logon] as the player and the scan (guest refused: anonymous once; a guest session the user
     * did not ask for, [chosenGuest] false, throws [GuestSessionException]).
     */
    suspend fun open(host: String, auth: AuthenticationContext, chosenGuest: Boolean) = runInterruptible(Dispatchers.IO) {
        check(!closed) { "closed" }
        this.host = host
        // With the PC off or asleep smbj would wait for minutes: here it fails within a few seconds.
        Socket().use { it.connect(InetSocketAddress(host, HostScanner.SMB_PORT), CONNECT_TIMEOUT_MS) }
        val logon = SmbManager.logon(client, socketFactory, host, chosenGuest, auth)
        synchronized(lock) {
            if (closed) {
                runCatching { logon.socket?.close() }
                runCatching { logon.connection.close(true) }
                throw IOException("closed")
            }
            connection = logon.connection
            session = logon.session
            socket = logon.socket
        }
    }

    private fun requireSession(): Session = synchronized(lock) {
        session?.takeIf { !closed } ?: throw IOException("Not connected")
    }

    /**
     * Disk shares of the PC (already passed through [ShareFilter]), via the "srvsvc" pipe of IPC$.
     * A failure of the listing itself is an [IOException] (the caller shows error_shares).
     */
    suspend fun listShares(): List<RawShare> = runInterruptible(Dispatchers.IO) {
        val s = requireSession()
        val pipeShare = s.connectShare("IPC$") as? PipeShare ?: throw IOException("IPC$ is not a pipe share")
        pipeShare.use { ps ->
            val pipe = ps.open(
                "srvsvc",
                SMB2ImpersonationLevel.Impersonation,
                EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                EnumSet.noneOf(SMB2CreateOptions::class.java),
            )
            try {
                Srvsvc.parseBindAck(pipe.transact(Srvsvc.bindPdu(1)))
                val reader = Srvsvc.PduReader()
                reader.append(pipe.transact(Srvsvc.shareEnumPdu(Srvsvc.SHARE_ENUM_CALL_ID, "\\\\$host")))
                val fragments = ArrayList<ByteArray>()
                val buffer = ByteArray(Srvsvc.MAX_FRAG * 4)
                while (true) {
                    // A read may hold part of a fragment or several: cut by frag_length, read more when incomplete.
                    var pdu = reader.next()
                    while (pdu == null) {
                        val n = pipe.read(buffer)
                        if (n <= 0) throw IOException("Pipe closed before the last fragment")
                        reader.append(buffer.copyOf(n))
                        pdu = reader.next()
                    }
                    fragments.add(pdu)
                    if (Srvsvc.isLastFragment(pdu)) break
                    if (fragments.size >= MAX_FRAGMENTS) throw IOException("Too many RPC fragments")
                }
                ShareFilter.visible(Srvsvc.parseShareEnum(Srvsvc.reassemble(fragments)))
            } finally {
                // After a timeout the thread is interrupted: clear it, or closing the handles would fail.
                Thread.interrupted()
                runCatching { pipe.close() }
            }
        }
    }

    /**
     * Sub-folders of [path] in [share] ("" = share root), sorted with [ExplorerSort] and capped at
     * [FolderCap.MAX]; hidden/system entries and names starting with '.' or '$' are left out like in the scan.
     * The summary counts folders and videos of the whole listing, also beyond the cap.
     */
    suspend fun listFolders(share: String, path: String): FolderListing = runInterruptible(Dispatchers.IO) {
        val disk = diskShare(share)
        val folders = ArrayList<String>()
        var videos = 0
        for (info in disk.list(path)) {
            val name = info.fileName
            if (name.startsWith(".") || name.startsWith("$")) continue
            val hidden = listOf(FileAttributes.FILE_ATTRIBUTE_HIDDEN, FileAttributes.FILE_ATTRIBUTE_SYSTEM)
                .any { EnumWithValue.EnumUtils.isSet(info.fileAttributes, it) }
            if (hidden) continue
            if (EnumWithValue.EnumUtils.isSet(info.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY)) {
                folders.add(name)
            } else if (SmbPaths.isVideo(name)) {
                videos++
            }
        }
        folders.sortWith(ExplorerSort)
        FolderListing(FolderCap.apply(folders), FolderCap.isCapped(folders.size), ListingSummary(folders.size, videos))
    }

    private fun diskShare(name: String): DiskShare {
        synchronized(lock) { shares[name]?.takeIf { it.isConnected }?.let { return it } }
        val s = requireSession()
        val disk = s.connectShare(name) as? DiskShare ?: throw IOException("The share is not a disk share")
        synchronized(lock) { shares[name] = disk }
        return disk
    }

    /** Socket first (as [SmbManager.reset]): smbj's close would wait for whoever is stuck writing. */
    override fun close() {
        val conn: Connection?
        val sock: Socket?
        synchronized(lock) {
            closed = true
            conn = connection
            sock = socket
            connection = null
            session = null
            socket = null
            shares.clear()
        }
        runCatching { sock?.close() }
        runCatching { conn?.close(true) }
        runCatching { if (conn != null) client.close() }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 6_000
        private const val USER_TIMEOUT_MS = 15_000
        private const val MAX_FRAGMENTS = 64

        /** Credentials for [open]: guest, or user/password/domain. Not logged anywhere. */
        fun credentials(guest: Boolean, user: String, password: String, domain: String): AuthenticationContext =
            if (guest) AuthenticationContext.guest() else AuthenticationContext(user, password.toCharArray(), domain)
    }
}
