package it.homecinema.tv.library.scan

import it.homecinema.tv.data.smb.SmbManager
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import java.io.IOException

/** Lists a folder through the shared session; no retries, no reset(). */
class SmbRemoteLister(private val server: SmbServer) : RemoteLister {
    @Throws(IOException::class)
    override fun list(path: String): List<RemoteEntry> = try {
        SmbManager.listForScan(server, path).map {
            RemoteEntry(it.name, it.path, it.isFolder, it.size, it.modifiedMs)
        }
    } catch (e: IOException) {
        throw e
    } catch (e: RuntimeException) {
        // smbj reports server errors with unchecked exceptions.
        throw IOException(e.javaClass.simpleName, e)
    }
}
