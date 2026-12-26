package it.homecinema.tv.library

import android.util.Log
import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.model.WalkResult
import it.homecinema.tv.library.parse.FolderClassifier
import it.homecinema.tv.library.scan.SmbWalker
import it.homecinema.tv.source.ACCESS_REDUCED
import it.homecinema.tv.source.FileTreeSource
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.source.ScanAccess
import it.homecinema.tv.source.ServerSource
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.source.SourceUnavailable
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Reads a source that is a tree of files: walks its folders and classifies the names found.
 * It holds the walk locks, so a repository keeps a single instance.
 */
class FileTreeReader(
    private val accessFor: (LibrarySource) -> ScanAccess,
    private val currentYear: () -> Int,
    private val ioDispatcher: CoroutineDispatcher,
    private val defaultDispatcher: CoroutineDispatcher,
) : LibraryReader {
    /**
     * Held for the length of a folder walk, so a new one starts only after a cancelled one has stopped listing. The
     * network sources share a session, hence one lock; each local source has its own, so that a hung drive does not
     * block the others.
     */
    private val networkWalkLock = Mutex()
    private val localWalkLocks = ConcurrentHashMap<String, Mutex>()

    override suspend fun read(source: LibrarySource, previous: Library?, onProgress: (Int) -> Unit): ReadResult {
        val t0 = System.nanoTime()
        val (walk, level) = when (source) {
            is FileTreeSource -> walk(source, previous, onProgress)
            is ServerSource -> error("not a folder")
        }
        log("walk: entries=${walk.entries.size} unreadable=${walk.failedDirs.size} time_ms=${ms(t0)}")

        val t1 = System.nanoTime()
        val recognized = withContext(defaultDispatcher) { FolderClassifier.classify(walk.entries, currentYear()) }
        log("classification: items=${recognized.size} time_ms=${ms(t1)}")
        return ReadResult(recognized, walk.failedDirs, level)
    }

    override fun problem(source: LibrarySource, error: Throwable): SourceProblem = accessFor(source).problem(error)

    /** One blocking walk of [source], with the checks that make it believable. */
    private suspend fun walk(
        source: FileTreeSource,
        previous: Library?,
        onProgress: (Int) -> Unit,
    ): Pair<WalkResult, StorageAccess?> {
        val access = accessFor(source)
        val lock = if (source is LocalSource) localWalkLocks.getOrPut(source.id) { Mutex() } else networkWalkLock
        return lock.withLock {
            withContext(ioDispatcher) {
                ensureActive()
                access.ensureAvailable(source)
                val level = access.accessLevel(source)
                if (previous?.scanAccess == StorageAccess.FULL.name && level == StorageAccess.LIMITED) {
                    throw SourceUnavailable(ACCESS_REDUCED)
                }
                val lister = access.lister(source)
                // The walk blocks and does not see cancellation by itself: checked before every listing.
                val whileActive = object : RemoteLister {
                    override fun list(path: String): List<RemoteEntry> {
                        ensureActive()
                        return lister.list(path)
                    }
                }
                val walked = SmbWalker(whileActive).walk(source.rootPath, onProgress)
                // A drive or a permission lost on the way leaves folders out without any error.
                access.ensureAvailable(source)
                if (level == StorageAccess.FULL && access.accessLevel(source) != level) {
                    throw SourceUnavailable(ACCESS_REDUCED)
                }
                walked to level
            }
        }
    }

    private fun ms(startNanos: Long) = (System.nanoTime() - startNanos) / 1_000_000

    // android.util.Log is not available in JVM tests: logging must never make anything fail.
    private fun log(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private companion object {
        const val TAG = "FilmLibrary"
    }
}
