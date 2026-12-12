package it.homecinema.tv.library.store

import it.homecinema.tv.library.model.Library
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
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Store in a single JSON file. Writes are atomic: the data goes to `<file>.tmp` and is then moved
 * onto the real file. An unreadable file, or one with a version higher than the supported one, is
 * renamed `<file>.bad` (so it is not lost) and `load()` returns null.
 */
class JsonLibraryStore(private val file: File) : LibraryStore {
    private val mutex = Mutex()
    private val tmpFile get() = File(file.path + ".tmp")
    private val badFile get() = File(file.path + ".bad")

    override suspend fun load(): Library? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!file.isFile) return@withContext null
            val library = try {
                json.decodeFromString<Library>(file.readText(StandardCharsets.UTF_8))
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IOException) {
                null
            }
            if (library == null || library.version > SUPPORTED_VERSION || library.version < 1) {
                quarantine()
                null
            } else {
                library
            }
        }
    }

    override suspend fun save(library: Library) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                file.absoluteFile.parentFile?.mkdirs()
                val tmp = tmpFile
                FileOutputStream(tmp).use { out ->
                    out.write(json.encodeToString(Library.serializer(), library).toByteArray(StandardCharsets.UTF_8))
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
                Files.deleteIfExists(file.toPath())
                Files.deleteIfExists(tmpFile.toPath())
            }
        }
    }

    private fun quarantine() {
        try {
            Files.move(file.toPath(), badFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            // If it cannot be renamed, try to get it out of the way: the next save() replaces it anyway.
            file.delete()
        }
    }

    companion object {
        /** Schema version this app can read. */
        const val SUPPORTED_VERSION = 1

        internal val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true // `version` must always be written, even if it has the default value
        }
    }
}
