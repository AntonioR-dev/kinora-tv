package it.homecinema.tv.user

import it.homecinema.tv.user.model.UserState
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
 * User state in a single JSON file, with atomic writes (`<file>.tmp` then move), like the
 * library store. An unreadable file or one with a higher version is renamed `<file>.bad` and `load()`
 * returns null. It is a different file from the library one: "Remove folder" does not touch it.
 */
class JsonUserStateStore(private val file: File) : UserStateStore {
    private val mutex = Mutex()
    private val tmpFile get() = File(file.path + ".tmp")
    private val badFile get() = File(file.path + ".bad")

    override suspend fun load(): UserState? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!file.isFile) return@withContext null
            val state = try {
                json.decodeFromString<UserState>(file.readText(StandardCharsets.UTF_8))
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IOException) {
                null
            }
            if (state == null || state.version > SUPPORTED_VERSION || state.version < 1) {
                quarantine()
                null
            } else {
                state
            }
        }
    }

    override suspend fun save(state: UserState) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                file.absoluteFile.parentFile?.mkdirs()
                val tmp = tmpFile
                FileOutputStream(tmp).use { out ->
                    out.write(json.encodeToString(UserState.serializer(), state).toByteArray(StandardCharsets.UTF_8))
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

    private fun quarantine() {
        try {
            Files.move(file.toPath(), badFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            // If it cannot be renamed it is removed from the way: the next save() replaces it anyway.
            file.delete()
        }
    }

    companion object {
        /** Schema version this app can read. */
        const val SUPPORTED_VERSION = 1

        const val DEFAULT_PROFILE = "default"

        /** `filesDir/user/state-<profileId>.json`. */
        fun fileFor(filesDir: File, profileId: String = DEFAULT_PROFILE): File =
            File(filesDir, "user/state-$profileId.json")

        internal val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true // `version` and `profileId` must always be written
        }
    }
}
