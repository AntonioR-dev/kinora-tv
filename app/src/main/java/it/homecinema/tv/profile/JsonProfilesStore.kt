package it.homecinema.tv.profile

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
 * The profile registry in a single JSON file, with the same rules as the user state store: atomic writes
 * (`<file>.tmp` then move); an unreadable file or one with a wrong version is renamed `<file>.bad` and
 * `load()` returns null.
 */
class JsonProfilesStore(
    private val file: File,
    /** Sets an unreadable file aside (replaceable in tests). */
    private val rename: (File, File) -> Unit = { from, to ->
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
    },
) : ProfilesStore {
    private val mutex = Mutex()
    private val tmpFile get() = File(file.path + ".tmp")
    private val badFile get() = File(file.path + ".bad")

    override suspend fun load(): ProfilesFile? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!file.isFile) return@withContext null
            val registry = try {
                json.decodeFromString<ProfilesFile>(file.readText(StandardCharsets.UTF_8))
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IOException) {
                null
            }
            if (registry == null || registry.version > SUPPORTED_VERSION || registry.version < 1) {
                quarantine()
                null
            } else {
                registry
            }
        }
    }

    override suspend fun wasQuarantined(): Boolean = withContext(Dispatchers.IO) { badFile.exists() }

    override suspend fun save(file: ProfilesFile) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val target = this@JsonProfilesStore.file
                target.absoluteFile.parentFile?.mkdirs()
                val tmp = tmpFile
                FileOutputStream(tmp).use { out ->
                    out.write(json.encodeToString(ProfilesFile.serializer(), file).toByteArray(StandardCharsets.UTF_8))
                    out.fd.sync()
                }
                try {
                    Files.move(
                        tmp.toPath(), target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    private fun quarantine() {
        try {
            rename(file, badFile)
        } catch (_: IOException) {
            // If it cannot be renamed, leave the marker first (see wasQuarantined), then remove it from the way.
            try {
                badFile.createNewFile()
            } catch (_: IOException) {
                return // no marker: keep the unreadable file, so it is found again
            }
            file.delete()
        }
    }

    companion object {
        /** Schema version this app can read. */
        const val SUPPORTED_VERSION = 1

        /** `filesDir/profiles/profiles.json`. */
        fun fileFor(filesDir: File): File = File(filesDir, "profiles/profiles.json")

        private val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true // `version` must always be written
        }
    }
}
