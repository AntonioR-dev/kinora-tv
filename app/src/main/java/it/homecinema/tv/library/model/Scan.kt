package it.homecinema.tv.library.model

import java.io.IOException

data class RemoteEntry(val name: String, val path: String, val isFolder: Boolean, val size: Long, val modifiedMs: Long)

/** The source stopped answering: the walk ends and nothing it saw is used. */
class ListingTimedOut : IOException("listing timed out")

/** Blocking; call it on an IO thread. */
fun interface RemoteLister {
    @Throws(IOException::class)
    fun list(path: String): List<RemoteEntry>
}

/** dirs = folder names from the drive/share (included) down to the file. File at the root: emptyList(). */
data class ScannedFile(val path: String, val name: String, val size: Long, val modifiedMs: Long, val dirs: List<String>)

/** Direct child of the saved folder. */
data class TopEntry(val name: String, val path: String, val isFolder: Boolean, val files: List<ScannedFile>)

data class WalkResult(val entries: List<TopEntry>, val failedDirs: List<String>)
