package it.homecinema.tv.library.scan

import android.util.Log
import it.homecinema.tv.BuildConfig
import it.homecinema.tv.library.model.ListingTimedOut
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.model.ScannedFile
import it.homecinema.tv.library.model.TopEntry
import it.homecinema.tv.library.model.WalkResult
import it.homecinema.tv.source.SourceUnavailable
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/**
 * Walks the tree under the saved folder sequentially (blocking, IO thread).
 * The root is at depth 0: folders are read down to depth [maxDepth] inclusive.
 */
class SmbWalker(private val lister: RemoteLister, private val maxDepth: Int = 4) {

    private class Counters(var folders: Int = 0, var files: Int = 0)

    /** Throws only if the root cannot be read. A subfolder that cannot be read goes into failedDirs. */
    @Throws(IOException::class)
    fun walk(root: String, onFolder: (Int) -> Unit = {}): WalkResult {
        val started = System.nanoTime()
        val counters = Counters()
        val failed = ArrayList<String>()

        val rootEntries = lister.list(root)
        counters.folders++
        onFolder(counters.folders)

        val tops = ArrayList<TopEntry>()
        for (entry in rootEntries) {
            if (entry.isFolder) {
                if (isSkippedFolder(entry.name)) continue
                val files = ArrayList<ScannedFile>()
                walkFolder(entry, 1, listOf(entry.name), files, failed, counters, onFolder)
                // A folder without readable videos produces no unit; if it could not be read, failedDirs covers it.
                if (files.isNotEmpty()) tops += TopEntry(entry.name, entry.path, true, files)
            } else if (isWantedFile(entry)) {
                counters.files++
                tops += TopEntry(entry.name, entry.path, false, listOf(toScanned(entry, emptyList())))
            }
        }

        debugLog(counters, started, failed.size)
        return WalkResult(tops, failed)
    }

    private fun walkFolder(
        folder: RemoteEntry,
        depth: Int,
        dirs: List<String>,
        out: MutableList<ScannedFile>,
        failed: MutableList<String>,
        counters: Counters,
        onFolder: (Int) -> Unit,
    ) {
        if (depth > maxDepth) return
        val children = try {
            lister.list(folder.path)
        } catch (e: Exception) {
            // A source that went away or stopped answering fails the whole scan.
            if (e is CancellationException || e is InterruptedException) throw e
            if (e is ListingTimedOut || e is SourceUnavailable) throw e
            failed += folder.path
            return
        }
        counters.folders++
        onFolder(counters.folders)
        for (child in children) {
            if (child.isFolder) {
                if (isSkippedFolder(child.name)) continue
                walkFolder(child, depth + 1, dirs + child.name, out, failed, counters, onFolder)
            } else if (isWantedFile(child)) {
                counters.files++
                out += toScanned(child, dirs)
            }
        }
    }

    private fun toScanned(e: RemoteEntry, dirs: List<String>) =
        ScannedFile(e.path, e.name, e.size, e.modifiedMs, dirs)

    private fun debugLog(c: Counters, startedNanos: Long, failedCount: Int) {
        if (!BuildConfig.DEBUG) return
        val ms = (System.nanoTime() - startedNanos) / 1_000_000
        // In JVM tests Log is not available: logging must never make the walk fail.
        runCatching { Log.i(TAG, "walk: folders=${c.folders} files=${c.files} unread=$failedCount time_ms=$ms") }
    }

    private companion object {
        const val TAG = "FilmScan"
        const val MIN_FILE_SIZE = 1L * 1024 * 1024
        const val SAMPLE_MAX_SIZE = 500L * 1024 * 1024

        val skippedFolders = setOf(
            "sample", "samples", "extra", "extras", "bonus", "featurettes", "trailers",
            "behind the scenes", "\$recycle.bin", "system volume information",
        )

        fun isSkippedFolder(name: String) = name.trim().lowercase(Locale.ROOT) in skippedFolders

        fun isWantedFile(e: RemoteEntry): Boolean {
            if (e.size < MIN_FILE_SIZE) return false
            if (e.size < SAMPLE_MAX_SIZE && hasSampleToken(e.name)) return false
            return true
        }

        /** "sample" token between separators (dot, hyphen, space, brackets...), case-insensitive. */
        fun hasSampleToken(name: String): Boolean {
            val base = name.substringBeforeLast('.', name)
            return base.split(Regex("[^\\p{L}\\p{N}]+")).any { it.equals("sample", ignoreCase = true) }
        }
    }
}
