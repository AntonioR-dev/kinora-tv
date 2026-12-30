package it.homecinema.tv.library.store

import it.homecinema.tv.library.model.FIXES_VERSION
import it.homecinema.tv.library.model.TitleFixes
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

/** The fixes of one source. */
interface FixStore {
    /** Empty if there is none. Throws if the file is there and cannot be read: saving over it would lose it. */
    suspend fun load(): TitleFixes

    /** Throws if nothing was written. */
    suspend fun save(fixes: TitleFixes)

    suspend fun clear()
}

/** For tests: kept in memory only. */
class MemoryFixStore : FixStore {
    @Volatile private var fixes = TitleFixes()
    override suspend fun load(): TitleFixes = fixes
    override suspend fun save(fixes: TitleFixes) {
        this.fixes = fixes
    }
    override suspend fun clear() {
        fixes = TitleFixes()
    }
}

/**
 * `fixes.json`: atomic writes like the library store. A file that is not valid, or of a newer version, is
 * renamed `<file>.bad`.
 */
class JsonFixStore(private val file: File) : FixStore {
    private val mutex = Mutex()
    private val tmpFile get() = File(file.path + ".tmp")
    private val badFile get() = File(file.path + ".bad")

    override suspend fun load(): TitleFixes = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!file.isFile) return@withContext TitleFixes()
            val text = file.readText(StandardCharsets.UTF_8)
            val fixes = try {
                JsonLibraryStore.json.decodeFromString<TitleFixes>(text)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            if (fixes != null && fixes.version in 1..FIXES_VERSION) return@withContext fixes
            Files.move(file.toPath(), badFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            TitleFixes()
        }
    }

    override suspend fun save(fixes: TitleFixes) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                file.absoluteFile.parentFile?.mkdirs()
                val tmp = tmpFile
                FileOutputStream(tmp).use { out ->
                    out.write(
                        JsonLibraryStore.json.encodeToString(TitleFixes.serializer(), fixes)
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
                // The set-aside copy too: it holds file paths.
                for (f in listOf(file, tmpFile, badFile)) {
                    try {
                        Files.deleteIfExists(f.toPath())
                    } catch (_: IOException) {
                        // The others are still deleted.
                    }
                }
            }
        }
    }
}
