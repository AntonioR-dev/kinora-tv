package it.homecinema.tv.segments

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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A fresh cache entry. Empty [segments] are a negative result ("this episode has no data"). */
data class CacheHit(val segments: Segments)

/**
 * Segment cache in a single JSON file (atomic writes: `<file>.tmp` then move). Loaded lazily; an
 * unreadable or corrupt file counts as empty and is never an error. Positive entries live 30 days,
 * negative ones 7; at most 1,000 entries are kept (oldest first out). Entries written by an older version of
 * the format are misses (version 1 knew nothing about credits, version 2 kept only one).
 */
class SegmentCache(private val file: File) {
    private val mutex = Mutex()
    private var entries: MutableMap<String, Entry>? = null

    @Serializable
    private data class StoredRange(val kind: SkipKind, val startMs: Long, val endMs: Long)

    @Serializable
    private data class StoredCredits(val startMs: Long, val endMs: Long? = null)

    @Serializable
    private data class Entry(
        val fetchedMs: Long,
        val ranges: List<StoredRange>,
        // Not called "credits": version 2 stored a single object under that name, which would not decode as a list.
        val creditsList: List<StoredCredits> = emptyList(),
        // The default is what a file without this field was written by, not the current version.
        val version: Int = 1,
    )

    @Serializable
    private data class FileModel(val entries: Map<String, Entry> = emptyMap())

    suspend fun get(key: String, nowMs: Long): CacheHit? = mutex.withLock {
        val entry = loaded()[key] ?: return@withLock null
        if (entry.version != CURRENT_VERSION) return@withLock null
        val ttl = if (entry.ranges.isEmpty() && entry.creditsList.isEmpty()) NEGATIVE_TTL_MS else POSITIVE_TTL_MS
        if (entry.fetchedMs > nowMs || nowMs - entry.fetchedMs >= ttl) return@withLock null
        CacheHit(
            Segments(
                entry.ranges.map { SkipRange(it.kind, it.startMs, it.endMs) },
                entry.creditsList.map { CreditsMark(it.startMs, it.endMs) },
            ),
        )
    }

    suspend fun put(key: String, segments: Segments, nowMs: Long) {
        mutex.withLock {
            val map = loaded()
            map[key] = Entry(
                fetchedMs = nowMs,
                ranges = segments.skips.map { StoredRange(it.kind, it.startMs, it.endMs) },
                creditsList = segments.credits.map { StoredCredits(it.startMs, it.endMs) },
                version = CURRENT_VERSION,
            )
            if (map.size > MAX_ENTRIES) {
                map.entries.sortedBy { it.value.fetchedMs }.take(map.size - MAX_ENTRIES).forEach { map.remove(it.key) }
            }
            try {
                write(map)
            } catch (_: IOException) {
                // The in-memory copy is still correct; the next put retries the write.
            }
        }
    }

    /** Forgets everything: empties the in-memory copy and deletes the file (safe if it does not exist). */
    suspend fun clear() {
        mutex.withLock {
            entries = mutableMapOf()
            withContext(Dispatchers.IO) {
                file.delete()
                File(file.path + ".tmp").delete()
            }
        }
    }

    private suspend fun loaded(): MutableMap<String, Entry> {
        entries?.let { return it }
        val read = withContext(Dispatchers.IO) { readFile() }
        return read.also { entries = it }
    }

    private fun readFile(): MutableMap<String, Entry> {
        if (!file.isFile) return mutableMapOf()
        return try {
            json.decodeFromString<FileModel>(file.readText(StandardCharsets.UTF_8)).entries.toMutableMap()
        } catch (_: SerializationException) {
            mutableMapOf()
        } catch (_: IllegalArgumentException) {
            mutableMapOf()
        } catch (_: IOException) {
            mutableMapOf()
        }
    }

    private suspend fun write(map: Map<String, Entry>) = withContext(Dispatchers.IO) {
        file.absoluteFile.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(json.encodeToString(FileModel.serializer(), FileModel(map)).toByteArray(StandardCharsets.UTF_8))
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

    companion object {
        const val MAX_ENTRIES = 1_000
        private const val CURRENT_VERSION = 3
        const val POSITIVE_TTL_MS = 30L * 24 * 60 * 60 * 1000
        const val NEGATIVE_TTL_MS = 7L * 24 * 60 * 60 * 1000

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
