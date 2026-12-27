package it.homecinema.tv.source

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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One saved source. */
@Serializable
data class SourceEntry(
    val id: String,
    /** A string, so that a type added by a later version is kept instead of making the file unreadable. */
    val type: String,
    /** What the type needs to find its folder. */
    val fields: Map<String, String> = emptyMap(),
    /** Encrypted (see [it.homecinema.tv.data.SecretBox]); null when the login has no password. */
    val password: String? = null,
    /** True if its library is the one saved before sources had a folder each. */
    val legacyStore: Boolean = false,
    /** Not written by this version: what a scan was allowed to read is saved with its library. */
    val lastScanAccess: String? = null,
    val addedMs: Long = 0,
) {
    // The fields hold host and user names: they must not end up in a log.
    override fun toString() = "SourceEntry($type)"

    companion object {
        const val TYPE_SMB = "smb"
        const val TYPE_LOCAL = "local"
        const val TYPE_PLEX = "plex"
        const val TYPE_JELLYFIN = "jellyfin"
    }
}

/** The source registry, saved in `filesDir/sources/sources.json`. */
@Serializable
data class SourcesFile(
    val version: Int = 1,
    /** The source of the profiles that have not chosen one. */
    val defaultId: String? = null,
    val sources: List<SourceEntry> = emptyList(),
)

/** The registry was written by a later version of the app: it is left as it is, for that version to find. */
class NewerRegistryException : IOException("registry of a newer version")

/** Where the registry is kept. */
interface SourcesStore {
    /**
     * Null if there is no registry, or it was unreadable and has been set aside. Throws if it cannot be read now,
     * and [NewerRegistryException] if it is not for this version to read.
     */
    suspend fun load(): SourcesFile?

    /** True if a registry has ever been set aside: it may have named sources the current one does not. */
    suspend fun wasQuarantined(): Boolean

    suspend fun save(file: SourcesFile)
}

/**
 * The registry in a single JSON file. Writes are atomic (`<file>.tmp` then move). A file of a newer version is
 * not touched. A file that cannot be understood is replaced by `<file>.bad`: a copy without the passwords,
 * which nothing could remove any more, or an empty marker if it is not even a JSON object. A failure to read
 * it is thrown instead: the file may be good.
 */
class JsonSourceStore(private val file: File) : SourcesStore {
    private val mutex = Mutex()
    private val tmpFile get() = File(file.path + ".tmp")
    private val badFile get() = File(file.path + ".bad")

    override suspend fun load(): SourcesFile? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext null
            val text = file.readText(StandardCharsets.UTF_8)
            val tree = try {
                json.parseToJsonElement(text) as? JsonObject
            } catch (_: IllegalArgumentException) { // SerializationException included
                null
            }
            // Looked at first: a newer format need not decode as this one.
            val version = (tree?.get("version") as? JsonPrimitive)?.content?.toLongOrNull()
            if (version != null && version > SUPPORTED_VERSION) throw NewerRegistryException()
            val registry = tree?.let {
                try {
                    json.decodeFromJsonElement(SourcesFile.serializer(), it)
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
            if (registry == null || registry.version != SUPPORTED_VERSION) {
                quarantine(tree)
                null
            } else {
                registry
            }
        }
    }

    override suspend fun wasQuarantined(): Boolean = withContext(Dispatchers.IO) { badFile.exists() }

    override suspend fun save(file: SourcesFile) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val target = this@JsonSourceStore.file
                target.absoluteFile.parentFile?.mkdirs()
                val tmp = tmpFile
                FileOutputStream(tmp).use { out ->
                    out.write(json.encodeToString(SourcesFile.serializer(), file).toByteArray(StandardCharsets.UTF_8))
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

    private fun quarantine(tree: JsonObject?) {
        // The marker first (see wasQuarantined). If it cannot be written, this throws and the file stays.
        badFile.writeText(tree?.let { withoutPasswords(it).toString() }.orEmpty(), StandardCharsets.UTF_8)
        tmpFile.delete()
        file.delete() // if it stays, the next save() replaces it
    }

    private fun withoutPasswords(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.filterKeys { !it.contains("password", ignoreCase = true) }
                .mapValues { withoutPasswords(it.value) },
        )
        is JsonArray -> JsonArray(element.map { withoutPasswords(it) })
        else -> element
    }

    companion object {
        const val SUPPORTED_VERSION = 1

        /** `filesDir/sources/sources.json`. */
        fun fileFor(filesDir: File): File = File(filesDir, "sources/sources.json")

        private val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true // `version` must always be written
        }
    }
}
