package it.homecinema.tv.data.smb

import com.hierynomus.msfscc.fileinformation.FileStandardInformation
import it.homecinema.tv.segments.ByteReader
import it.homecinema.tv.segments.Chapter
import it.homecinema.tv.segments.MkvChapters

/** Reads the chapter list of a Matroska file on an SMB share. Blocking: call it off the main thread. */
object SmbChapterReader {
    private val EXTENSIONS = listOf(".mkv", ".mka", ".webm")

    fun readChapters(server: SmbServer, path: String): List<Chapter> {
        if (EXTENSIONS.none { path.endsWith(it, ignoreCase = true) }) return emptyList()
        return try {
            val file = SmbManager.openFile(server, path)
            SmbManager.fileOpened()
            try {
                val size = file.getFileInformation(FileStandardInformation::class.java).endOfFile
                MkvChapters.read(ByteReader { offset, length -> readFully(file, offset, length) }, size)
            } finally {
                SmbManager.fileClosed()
                file.closeSilently()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readFully(file: com.hierynomus.smbj.share.File, offset: Long, length: Int): ByteArray {
        val buf = ByteArray(length)
        var total = 0
        while (total < length) {
            val n = file.read(buf, offset + total, total, length - total)
            if (n <= 0) break
            total += n
        }
        SmbManager.noteActivity()
        return if (total == length) buf else buf.copyOf(total)
    }
}
