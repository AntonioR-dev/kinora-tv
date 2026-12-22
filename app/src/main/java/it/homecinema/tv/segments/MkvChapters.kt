package it.homecinema.tv.segments

/** Positioned reads from a file; a short read at the end of the file is fine (fewer bytes, or none). */
fun interface ByteReader {
    fun read(offset: Long, length: Int): ByteArray
}

/** One chapter atom, in milliseconds. [endMs] is null when neither the atom nor a following one gives it. */
data class Chapter(val startMs: Long, val endMs: Long?, val name: String?)

/**
 * Minimal EBML reader for the Matroska Chapters element, which Media3's extractor ignores. Looks at the first
 * 64 KB of the file, follows the SeekHead to the Chapters element (or finds it directly before the first
 * cluster) and parses it from a single capped read. Never throws: anything unexpected gives an empty list.
 */
object MkvChapters {
    private val EXTENSIONS = listOf(".mkv", ".mka", ".webm")

    private const val HEAD_BYTES = 64 * 1024
    private const val CHAPTERS_MAX_BYTES = 256 * 1024
    private const val MAX_DEPTH = 8
    private const val UNKNOWN = -1L

    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_CHAPTERS = 0x1043A770L
    private const val ID_EDITION = 0x45B9L
    private const val ID_EDITION_DEFAULT = 0x45DBL
    private const val ID_EDITION_HIDDEN = 0x45BDL
    private const val ID_ATOM = 0xB6L
    private const val ID_TIME_START = 0x91L
    private const val ID_TIME_END = 0x92L
    private const val ID_ATOM_HIDDEN = 0x98L
    private const val ID_ATOM_ENABLED = 0x4598L
    private const val ID_DISPLAY = 0x80L
    private const val ID_CHAP_STRING = 0x85L

    /** True for the file names whose chapters can be read. */
    fun appliesTo(path: String): Boolean = EXTENSIONS.any { path.endsWith(it, ignoreCase = true) }

    fun read(reader: ByteReader, fileSize: Long): List<Chapter> =
        try {
            readOrThrow(reader, fileSize)
        } catch (_: Throwable) {
            emptyList()
        }

    private class Malformed : RuntimeException()

    /** An element header: [id] with marker bits, data between [start] and [end] (end is UNKNOWN for unknown size). */
    private class Header(val id: Long, val start: Int, val size: Long) {
        val end: Long get() = if (size == UNKNOWN) UNKNOWN else start + size
    }

    private fun readOrThrow(reader: ByteReader, fileSize: Long): List<Chapter> {
        if (fileSize <= 0) return emptyList()
        val head = reader.read(0, minOf(HEAD_BYTES.toLong(), fileSize).toInt())
        val ebml = header(head, 0) ?: return emptyList()
        if (ebml.id != ID_EBML || ebml.size == UNKNOWN || ebml.end > head.size) return emptyList()
        val segment = header(head, ebml.end.toInt()) ?: return emptyList()
        if (segment.id != ID_SEGMENT) return emptyList()
        val segmentStart = segment.start
        var seekPosition = UNKNOWN
        var pos = segmentStart
        while (pos < head.size) {
            val child = header(head, pos) ?: break
            if (child.id == ID_CLUSTER) break
            if (child.size == UNKNOWN) break
            if (child.id == ID_CHAPTERS) {
                if (child.end > head.size) break
                return parseChapters(head, child)
            }
            if (child.id == ID_SEEK_HEAD && seekPosition == UNKNOWN) {
                seekPosition = seekToChapters(head, child.start, minOf(child.end, head.size.toLong()).toInt())
            }
            pos = child.end.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (child.end > head.size) break
        }
        if (seekPosition < 0) return emptyList()
        val absolute = segmentStart + seekPosition
        if (absolute < 0 || absolute >= fileSize) return emptyList()
        val wanted = minOf(CHAPTERS_MAX_BYTES.toLong(), fileSize - absolute).toInt()
        val data = reader.read(absolute, wanted)
        val chapters = header(data, 0) ?: return emptyList()
        if (chapters.id != ID_CHAPTERS || chapters.size == UNKNOWN || chapters.end > data.size) return emptyList()
        return parseChapters(data, chapters)
    }

    /** SeekPosition of the Seek entry pointing at Chapters, or UNKNOWN. */
    private fun seekToChapters(buf: ByteArray, start: Int, end: Int): Long {
        var pos = start
        while (pos < end) {
            val seek = header(buf, pos) ?: return UNKNOWN
            val seekEnd = seek.end
            if (seekEnd == UNKNOWN || seekEnd > end) return UNKNOWN
            if (seek.id == ID_SEEK) {
                var target = UNKNOWN
                var position = UNKNOWN
                var p = seek.start
                while (p < seekEnd) {
                    val f = header(buf, p) ?: return UNKNOWN
                    if (f.end == UNKNOWN || f.end > seekEnd) return UNKNOWN
                    when (f.id) {
                        ID_SEEK_ID -> target = uint(buf, f.start, f.end.toInt())
                        ID_SEEK_POSITION -> position = uint(buf, f.start, f.end.toInt())
                    }
                    p = f.end.toInt()
                }
                if (target == ID_CHAPTERS && position >= 0) return position
            }
            pos = seekEnd.toInt()
        }
        return UNKNOWN
    }

    /** Picks the first non-hidden edition flagged as default, else the first non-hidden one. */
    private fun parseChapters(buf: ByteArray, chapters: Header): List<Chapter> {
        val end = chapters.end.toInt()
        var pos = chapters.start
        var chosen: Header? = null
        while (pos < end) {
            val edition = header(buf, pos) ?: return emptyList()
            if (edition.end == UNKNOWN || edition.end > end) return emptyList()
            if (edition.id == ID_EDITION) {
                val (default, hidden) = editionFlags(buf, edition)
                if (!hidden) {
                    if (default) {
                        chosen = edition
                        break
                    }
                    if (chosen == null) chosen = edition
                }
            }
            pos = edition.end.toInt()
        }
        val edition = chosen ?: return emptyList()
        val atoms = ArrayList<Chapter>()
        parseAtoms(buf, edition.start, edition.end.toInt(), 0, atoms)
        return fillEnds(atoms)
    }

    /** (EditionFlagDefault == 1, EditionFlagHidden == 1) of an edition. */
    private fun editionFlags(buf: ByteArray, edition: Header): Pair<Boolean, Boolean> {
        var default = false
        var hidden = false
        var pos = edition.start
        val end = edition.end.toInt()
        while (pos < end) {
            val f = header(buf, pos) ?: throw Malformed()
            if (f.end == UNKNOWN || f.end > end) throw Malformed()
            when (f.id) {
                ID_EDITION_DEFAULT -> default = uint(buf, f.start, f.end.toInt()) == 1L
                ID_EDITION_HIDDEN -> hidden = uint(buf, f.start, f.end.toInt()) == 1L
            }
            pos = f.end.toInt()
        }
        return default to hidden
    }

    private fun parseAtoms(buf: ByteArray, start: Int, end: Int, depth: Int, out: MutableList<Chapter>) {
        if (depth > MAX_DEPTH) throw Malformed()
        var pos = start
        while (pos < end) {
            val atom = header(buf, pos) ?: throw Malformed()
            if (atom.end == UNKNOWN || atom.end > end) throw Malformed()
            if (atom.id == ID_ATOM) parseAtom(buf, atom, depth, out)
            pos = atom.end.toInt()
        }
    }

    private fun parseAtom(buf: ByteArray, atom: Header, depth: Int, out: MutableList<Chapter>) {
        if (depth > MAX_DEPTH) throw Malformed()
        var startNs = 0L
        var endNs = UNKNOWN
        var name: String? = null
        var hidden = false
        var enabled = true
        val children = ArrayList<Header>()
        var pos = atom.start
        val end = atom.end.toInt()
        while (pos < end) {
            val f = header(buf, pos) ?: throw Malformed()
            if (f.end == UNKNOWN || f.end > end) throw Malformed()
            val fEnd = f.end.toInt()
            when (f.id) {
                ID_TIME_START -> startNs = uint(buf, f.start, fEnd)
                ID_TIME_END -> endNs = uint(buf, f.start, fEnd)
                ID_ATOM_HIDDEN -> hidden = uint(buf, f.start, fEnd) == 1L
                ID_ATOM_ENABLED -> enabled = uint(buf, f.start, fEnd) != 0L
                ID_DISPLAY -> if (name == null) name = displayName(buf, f)
                ID_ATOM -> children.add(f)
            }
            pos = fEnd
        }
        if (hidden || !enabled) return
        out.add(Chapter(startNs / 1_000_000L, if (endNs < 0) null else endNs / 1_000_000L, name))
        for (child in children) parseAtom(buf, child, depth + 1, out)
    }

    private fun displayName(buf: ByteArray, display: Header): String? {
        var pos = display.start
        val end = display.end.toInt()
        while (pos < end) {
            val f = header(buf, pos) ?: throw Malformed()
            if (f.end == UNKNOWN || f.end > end) throw Malformed()
            if (f.id == ID_CHAP_STRING) {
                return String(buf, f.start, f.end.toInt() - f.start, Charsets.UTF_8).trimEnd('\u0000')
            }
            pos = f.end.toInt()
        }
        return null
    }

    private fun fillEnds(atoms: List<Chapter>): List<Chapter> =
        atoms.mapIndexed { i, c ->
            if (c.endMs != null) c else c.copy(endMs = atoms.getOrNull(i + 1)?.startMs)
        }

    /** Element header at [pos], or null when it does not fit in [buf]. Size UNKNOWN means "all ones". */
    private fun header(buf: ByteArray, pos: Int): Header? {
        if (pos < 0 || pos >= buf.size) return null
        val idLen = vintLength(buf[pos].toInt() and 0xFF)
        if (idLen == 0 || idLen > 4 || pos + idLen > buf.size) return null
        var id = 0L
        for (i in 0 until idLen) id = (id shl 8) or (buf[pos + i].toLong() and 0xFF)
        val sizePos = pos + idLen
        if (sizePos >= buf.size) return null
        val sizeLen = vintLength(buf[sizePos].toInt() and 0xFF)
        if (sizeLen == 0 || sizePos + sizeLen > buf.size) return null
        var size = (buf[sizePos].toLong() and 0xFF) and ((1L shl (8 - sizeLen)) - 1)
        var allOnes = size == (1L shl (8 - sizeLen)) - 1
        for (i in 1 until sizeLen) {
            val b = buf[sizePos + i].toLong() and 0xFF
            if (b != 0xFFL) allOnes = false
            size = (size shl 8) or b
        }
        if (allOnes) return Header(id, sizePos + sizeLen, UNKNOWN)
        if (size < 0) return null
        return Header(id, sizePos + sizeLen, size)
    }

    /** Length of a variable-length integer from its first byte (1..8), 0 when invalid. */
    private fun vintLength(first: Int): Int = if (first == 0) 0 else Integer.numberOfLeadingZeros(first) - 23

    private fun uint(buf: ByteArray, start: Int, end: Int): Long {
        val len = end - start
        if (len < 0 || len > 8) throw Malformed()
        var v = 0L
        for (i in start until end) v = (v shl 8) or (buf[i].toLong() and 0xFF)
        return v
    }
}
