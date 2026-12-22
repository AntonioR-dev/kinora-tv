package it.homecinema.tv.data.local

import it.homecinema.tv.segments.ByteReader
import it.homecinema.tv.segments.Chapter
import it.homecinema.tv.segments.MkvChapters
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Closes a file that another thread is reading: the system can kill a process that keeps a file open on a volume
 * being ejected. After [close] nothing is opened any more.
 */
class OpenFileGuard : Closeable {
    private var held: Closeable? = null
    private var closed = false

    /** false = closed in the meantime: [file] must not be read. */
    @Synchronized
    fun hold(file: Closeable): Boolean {
        if (closed) return false
        held = file
        return true
    }

    @Synchronized
    override fun close() {
        closed = true
        runCatching { held?.close() }
        held = null
    }
}

/** Reads the chapter list of a Matroska file on local storage. Blocking: call it off the main thread. */
object LocalChapterReader {
    fun readChapters(file: File, guard: OpenFileGuard = OpenFileGuard()): List<Chapter> {
        if (!MkvChapters.appliesTo(file.name)) return emptyList()
        return try {
            RandomAccessFile(file, "r").use { input ->
                if (!guard.hold(input)) return emptyList()
                MkvChapters.read(ByteReader { offset, length -> readFully(input, offset, length) }, input.length())
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readFully(input: RandomAccessFile, offset: Long, length: Int): ByteArray {
        val buffer = ByteArray(length)
        input.seek(offset)
        var total = 0
        while (total < length) {
            val n = input.read(buffer, total, length - total)
            if (n <= 0) break
            total += n
        }
        return if (total == length) buffer else buffer.copyOf(total)
    }
}
