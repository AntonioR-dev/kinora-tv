package it.homecinema.tv.library.store

import it.homecinema.tv.library.model.MetaCacheFile
import it.homecinema.tv.library.tmdb.MetadataLanguage
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The per-language metadata caches. */
interface MetaCacheStorage {
    /** null if there is no usable cache for [language]. */
    suspend fun load(language: String): MetaCacheFile?

    /** Replaces the cache of [language] with [transform] of the saved one, atomically. */
    suspend fun update(language: String, transform: (MetaCacheFile?) -> MetaCacheFile)

    suspend fun clear()
}

/**
 * One `meta-<tag>.json` per supported language in [dir], written atomically. It is only a cache: an unreadable
 * file, or one of another version or language, counts as missing and is overwritten by the next update.
 */
class JsonMetaCacheStore(private val dir: File) : MetaCacheStorage {
    private val mutex = Mutex()

    private fun fileFor(language: String) = File(dir, "meta-$language.json")

    override suspend fun load(language: String): MetaCacheFile? = mutex.withLock {
        withContext(Dispatchers.IO) { read(language) }
    }

    override suspend fun update(language: String, transform: (MetaCacheFile?) -> MetaCacheFile) {
        if (!MetadataLanguage.isSupported(language)) return
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val old = read(language)
                val new = transform(old)
                if (new == old) return@withContext
                dir.mkdirs()
                val file = fileFor(language)
                val tmp = File(file.path + ".tmp")
                FileOutputStream(tmp).use { out ->
                    out.write(
                        JsonLibraryStore.json.encodeToString(MetaCacheFile.serializer(), new)
                            .toByteArray(StandardCharsets.UTF_8),
                    )
                    out.fd.sync()
                }
                try {
                    Files.move(
                        tmp.toPath(), file.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    override suspend fun clear() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                dir.listFiles()?.filter { it.name.startsWith("meta-") }?.forEach { it.delete() }
            }
        }
    }

    private fun read(language: String): MetaCacheFile? {
        if (!MetadataLanguage.isSupported(language)) return null
        val file = fileFor(language)
        if (!file.isFile) return null
        val cache = try {
            JsonLibraryStore.json.decodeFromString<MetaCacheFile>(file.readText(StandardCharsets.UTF_8))
        } catch (_: IllegalArgumentException) { // SerializationException included
            null
        } catch (_: IOException) {
            null
        }
        return cache?.takeIf { it.version == VERSION && it.language == language }
    }

    private companion object {
        const val VERSION = 1
    }
}
