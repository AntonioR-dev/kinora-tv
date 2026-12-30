package it.homecinema.tv.library.store

import it.homecinema.tv.source.isNetworkId
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The library file, fixes and metadata caches of every source, under [dir] (`filesDir/library`).
 *
 * One source owns the files at the top of [dir] (`library.json`, `meta-*.json`, `fixes.json`): the library saved before
 * sources had a folder each, which stays where it is. Every other source uses `sources/<id>/`. The owner is
 * decided once and written to `legacy-owner`: the source recorded in `library.json`, else the first network
 * source asked for (no other kind existed before the folders). It does not change afterwards, even when the owner's library is removed.
 *
 * One instance per file (each store serializes its own writes), so keep a single [SourceStores] per process.
 */
class SourceStores(private val dir: File) {
    /** The store of the files at the top of [dir], whoever owns them. */
    val legacyLibrary = JsonLibraryStore(File(dir, "library.json"))

    private val legacyCache = JsonMetaCacheStore(dir)
    private val legacyFixes = JsonFixStore(File(dir, "fixes.json"))
    private val ownerFile = File(dir, "legacy-owner")

    private val lock = Mutex()
    private var owner: String? = null
    private var ownerSaved = false
    private val libraries = HashMap<String, JsonLibraryStore>()
    private val caches = HashMap<String, JsonMetaCacheStore>()
    private val fixes = HashMap<String, JsonFixStore>()

    suspend fun storeFor(sourceId: String): LibraryStore = lock.withLock {
        if (ownsLegacy(sourceId)) {
            legacyLibrary
        } else {
            libraries.getOrPut(sourceId) { JsonLibraryStore(File(folderOf(sourceId), "library.json")) }
        }
    }

    suspend fun cacheFor(sourceId: String): MetaCacheStorage = lock.withLock {
        if (ownsLegacy(sourceId)) {
            legacyCache
        } else {
            caches.getOrPut(sourceId) { JsonMetaCacheStore(folderOf(sourceId)) }
        }
    }

    suspend fun fixesFor(sourceId: String): FixStore = lock.withLock {
        if (ownsLegacy(sourceId)) {
            legacyFixes
        } else {
            fixes.getOrPut(sourceId) { JsonFixStore(File(folderOf(sourceId), "fixes.json")) }
        }
    }

    /** True if [sourceId] uses the files at the top of [dir]. Decides the owner if nobody has yet. */
    suspend fun isLegacy(sourceId: String): Boolean = lock.withLock { ownsLegacy(sourceId) }

    /**
     * Deletes what is saved for the sources not in [keep]: their folders under `sources/`, and the files at the
     * top of [dir] when the owner written in `legacy-owner` is one of them. Only for a registry read cleanly.
     */
    suspend fun sweep(keep: Set<String>) {
        lock.withLock {
            withContext(Dispatchers.IO) {
                File(dir, "sources").listFiles().orEmpty()
                    .filter { it.isDirectory && SAFE_ID.matches(it.name) && it.name !in keep }
                    .forEach {
                        libraries.remove(it.name)
                        caches.remove(it.name)
                        fixes.remove(it.name)
                        it.deleteRecursively()
                    }
            }
            // Only on a written owner: nothing is decided here, and the owner itself does not change.
            val recorded = withContext(Dispatchers.IO) {
                if (ownerFile.isFile) ownerFile.readText().trim() else null
            }
            if (recorded == null || !SAFE_ID.matches(recorded) || recorded in keep) return@withLock
            if (legacyLibrary.load()?.sourceId in keep) return@withLock
            legacyLibrary.clear()
            legacyCache.clear()
            legacyFixes.clear()
        }
    }

    private fun folderOf(sourceId: String): File {
        require(SAFE_ID.matches(sourceId)) { "unsafe source id" }
        return File(dir, "sources/$sourceId")
    }

    /** Called under [lock]. */
    private suspend fun ownsLegacy(sourceId: String): Boolean {
        if (!isNetworkId(sourceId)) return false
        owner?.let {
            if (!ownerSaved) save(it)
            return it == sourceId
        }
        val saved = withContext(Dispatchers.IO) {
            if (ownerFile.isFile) ownerFile.readText().trim().takeIf(String::isNotEmpty) else null
        }
        if (saved != null) {
            owner = saved
            ownerSaved = true
            return saved == sourceId
        }
        val recorded = legacyLibrary.load()?.sourceId?.takeIf(String::isNotBlank)
        // A source that already has its own folder is never moved onto the top files.
        if (recorded == null && withContext(Dispatchers.IO) { folderOf(sourceId).exists() }) return false
        val decided = recorded ?: sourceId
        owner = decided
        save(decided)
        return decided == sourceId
    }

    /** A failed write keeps the decision for this process and is retried at the next call. */
    private suspend fun save(id: String) {
        ownerSaved = withContext(Dispatchers.IO) {
            try {
                dir.mkdirs()
                val tmp = File(ownerFile.path + ".tmp")
                tmp.writeText(id)
                try {
                    Files.move(
                        tmp.toPath(), ownerFile.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), ownerFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                true
            } catch (_: IOException) {
                false
            }
        }
    }

    private companion object {
        val SAFE_ID = Regex("[A-Za-z0-9_-]+")
    }
}
