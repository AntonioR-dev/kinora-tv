package it.homecinema.tv.segments

import java.io.ByteArrayOutputStream
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MkvChaptersTest {
    // --- test-only EBML builder ---
    private fun idBytes(id: Long): ByteArray {
        var n = 4
        while (n > 1 && (id shr (8 * (n - 1))) and 0xFF == 0L) n--
        return ByteArray(n) { i -> (id shr (8 * (n - 1 - i))).toByte() }
    }

    private fun sizeBytes(size: Long): ByteArray {
        var n = 1
        while (size >= (1L shl (7 * n)) - 1) n++
        val v = size or (1L shl (7 * n))
        return ByteArray(n) { i -> (v shr (8 * (n - 1 - i))).toByte() }
    }

    private fun cat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun el(id: Long, vararg body: ByteArray): ByteArray {
        val data = cat(*body)
        return cat(idBytes(id), sizeBytes(data.size.toLong()), data)
    }

    private fun uintBytes(v: Long): ByteArray {
        var n = 1
        while (n < 8 && (v ushr (8 * n)) != 0L) n++
        return ByteArray(n) { i -> (v shr (8 * (n - 1 - i))).toByte() }
    }

    private fun uint(id: Long, v: Long) = el(id, uintBytes(v))
    private fun str(id: Long, s: String) = el(id, s.toByteArray(Charsets.UTF_8))

    private fun atom(startMs: Long?, endMs: Long?, name: String?, vararg extra: ByteArray): ByteArray {
        val parts = ArrayList<ByteArray>()
        if (startMs != null) parts.add(uint(0x91, startMs * 1_000_000))
        if (endMs != null) parts.add(uint(0x92, endMs * 1_000_000))
        if (name != null) parts.add(el(0x80, str(0x85, name), str(0x437C, "eng")))
        parts.addAll(extra)
        return el(0xB6, *parts.toTypedArray())
    }

    private fun chapters(vararg editions: ByteArray) = el(0x1043A770, *editions)
    private fun edition(vararg parts: ByteArray) = el(0x45B9, *parts)

    private val ebmlHeader = el(0x1A45DFA3, str(0x4282, "matroska"))
    private val info = el(0x1549A966, uint(0x2AD7B1, 1_000_000))

    private fun cluster(bytes: Int) = el(0x1F43B675, uint(0xE7, 0), el(0xA3, ByteArray(bytes)))

    private fun segment(vararg children: ByteArray, unknownSize: Boolean = false): ByteArray {
        val body = cat(*children)
        val size = if (unknownSize) {
            byteArrayOf(0x01, -1, -1, -1, -1, -1, -1, -1)
        } else {
            sizeBytes(body.size.toLong())
        }
        return cat(idBytes(0x18538067), size, body)
    }

    private fun seekHead(chaptersPos: Long): ByteArray {
        val pos = ByteArray(4) { i -> (chaptersPos shr (8 * (3 - i))).toByte() }
        return el(0x114D9B74, el(0x4DBB, el(0x53AB, idBytes(0x1043A770)), el(0x53AC, pos)))
    }

    private fun reader(data: ByteArray) = ByteReader { offset, length ->
        if (offset >= data.size) {
            ByteArray(0)
        } else {
            data.copyOfRange(offset.toInt(), minOf(data.size.toLong(), offset + length).toInt())
        }
    }

    private fun read(data: ByteArray) = MkvChapters.read(reader(data), data.size.toLong())

    private val sample = chapters(
        edition(
            atom(0, 60_000, "Intro"),
            atom(60_000, 1_200_000, "Chapter 01"),
        ),
    )

    // --- tests ---
    @Test fun seekHeadPathFindsChaptersBeyondFirst64Kb() {
        val seekLen = seekHead(0).size
        val beforeChapters = cat(info, cluster(100_000))
        val pos = (seekLen + beforeChapters.size).toLong()
        val file = cat(ebmlHeader, segment(seekHead(pos), info, cluster(100_000), sample))
        assertEquals(
            listOf(Chapter(0, 60_000, "Intro"), Chapter(60_000, 1_200_000, "Chapter 01")),
            read(file),
        )
    }

    @Test fun fallbackWalkFindsChaptersBeforeFirstCluster() {
        val file = cat(ebmlHeader, segment(info, sample, cluster(1_000)))
        assertEquals(2, read(file).size)
    }

    @Test fun noChaptersAnywhere() {
        assertEquals(emptyList<Chapter>(), read(cat(ebmlHeader, segment(info, cluster(1_000)))))
    }

    @Test fun nanosecondsConvertToMilliseconds() {
        val c = chapters(edition(el(0xB6, uint(0x91, 1_234_567_890L), uint(0x92, 2_000_999_999L))))
        assertEquals(listOf(Chapter(1_234, 2_000, null)), read(cat(ebmlHeader, segment(info, c, cluster(10)))))
    }

    @Test fun missingEndFilledFromNextAtomAndLastStaysNull() {
        val c = chapters(edition(atom(0, null, "A"), atom(30_000, null, "B"), atom(90_000, null, "C")))
        assertEquals(
            listOf(Chapter(0, 30_000, "A"), Chapter(30_000, 90_000, "B"), Chapter(90_000, null, "C")),
            read(cat(ebmlHeader, segment(info, c, cluster(10)))),
        )
    }

    @Test fun hiddenAndDisabledAtomsSkipped() {
        val c = chapters(
            edition(
                atom(0, 10_000, "Hidden", uint(0x98, 1)),
                atom(10_000, 20_000, "Off", uint(0x4598, 0)),
                atom(20_000, 30_000, "Shown", uint(0x98, 0), uint(0x4598, 1)),
            ),
        )
        assertEquals(listOf(Chapter(20_000, 30_000, "Shown")), read(cat(ebmlHeader, segment(info, c, cluster(10)))))
    }

    @Test fun defaultEditionIsPreferredOverFirst() {
        val c = chapters(
            edition(uint(0x45DB, 0), atom(0, 5_000, "First")),
            edition(uint(0x45DB, 1), atom(0, 6_000, "Second")),
        )
        assertEquals(listOf(Chapter(0, 6_000, "Second")), read(cat(ebmlHeader, segment(info, c, cluster(10)))))
    }

    @Test fun firstEditionWhenNoneIsDefault() {
        val c = chapters(edition(atom(0, 5_000, "First")), edition(atom(0, 6_000, "Second")))
        assertEquals(listOf(Chapter(0, 5_000, "First")), read(cat(ebmlHeader, segment(info, c, cluster(10)))))
    }

    @Test fun hiddenEditionSkipped() {
        val c = chapters(
            edition(uint(0x45BD, 1), uint(0x45DB, 1), atom(0, 5_000, "Hidden")),
            edition(atom(0, 6_000, "Shown")),
        )
        assertEquals(listOf(Chapter(0, 6_000, "Shown")), read(cat(ebmlHeader, segment(info, c, cluster(10)))))
    }

    @Test fun unknownElement45E3IsNotAnEditionFlag() {
        val c = chapters(edition(uint(0x45E3, 0), atom(0, 5_000, "Kept")))
        assertEquals(listOf(Chapter(0, 5_000, "Kept")), read(cat(ebmlHeader, segment(info, c, cluster(10)))))
    }

    @Test fun deeplyNestedAtomsDoNotOverflow() {
        var nested = atom(0, 1_000, "leaf")
        repeat(10_000) { nested = el(0xB6, uint(0x91, 0), nested) }
        val c = chapters(edition(nested))
        assertTrue("fixture must fit the 256 KB read", c.size < 256 * 1024)
        // Reached through the SeekHead path so the whole element is really parsed (it is over 64 KB).
        val pos = (seekHead(0).size + info.size + cluster(10).size).toLong()
        val file = cat(ebmlHeader, segment(seekHead(pos), info, cluster(10), c))
        assertEquals(emptyList<Chapter>(), read(file)) // depth limit hit: returns, does not throw
    }

    private fun bigSegment(declaredSize: Long, vararg children: ByteArray): ByteArray {
        val body = cat(*children)
        val size = ByteArray(8) { i -> if (i == 0) 0x01 else (declaredSize shr (8 * (7 - i))).toByte() }
        return cat(idBytes(0x18538067), size, body)
    }

    @Test fun segmentLargerThanTwoGibFallbackWalk() {
        val file = cat(ebmlHeader, bigSegment(3_000_000_000L, info, sample, cluster(100)))
        val r = reader(file)
        assertEquals(2, MkvChapters.read(r, 3_000_000_000L + ebmlHeader.size + 12).size)
    }

    @Test fun segmentLargerThanTwoGibSeekHeadPath() {
        val seekLen = seekHead(0).size
        val pos = (seekLen + info.size + cluster(100_000).size).toLong()
        val file = cat(ebmlHeader, bigSegment(3_000_000_000L, seekHead(pos), info, cluster(100_000), sample))
        assertEquals(2, MkvChapters.read(reader(file), 3_000_000_000L + ebmlHeader.size + 12).size)
    }

    @Test fun nestedAtomsInDocumentOrder() {
        val c = chapters(
            edition(
                atom(0, 100_000, "Parent", atom(0, 40_000, "Child1"), atom(40_000, 100_000, "Child2")),
                atom(100_000, 200_000, "Next"),
            ),
        )
        assertEquals(
            listOf("Parent", "Child1", "Child2", "Next"),
            read(cat(ebmlHeader, segment(info, c, cluster(10)))).map { it.name },
        )
    }

    @Test fun unknownSizeSegment() {
        val file = cat(ebmlHeader, segment(info, sample, cluster(100), unknownSize = true))
        assertEquals(2, read(file).size)
    }

    @Test fun emptyAndTruncatedAndGarbageGiveEmptyList() {
        assertEquals(emptyList<Chapter>(), MkvChapters.read(reader(ByteArray(0)), 0))
        assertEquals(emptyList<Chapter>(), MkvChapters.read(reader(ByteArray(0)), 1_000))
        val file = cat(ebmlHeader, segment(info, sample, cluster(10)))
        for (cut in 0 until file.size step 3) {
            MkvChapters.read(reader(file.copyOf(cut)), file.size.toLong()) // must not throw
        }
        assertEquals(emptyList<Chapter>(), read(file.copyOf(ebmlHeader.size + 20)))
        val random = Random(42)
        repeat(200) {
            val junk = ByteArray(random.nextInt(2_000)).also { random.nextBytes(it) }
            assertEquals(emptyList<Chapter>(), read(junk))
        }
    }

    @Test fun garbageAfterValidHeaderDoesNotThrow() {
        val random = Random(7)
        repeat(200) {
            val junk = ByteArray(300).also { random.nextBytes(it) }
            read(cat(ebmlHeader, idBytes(0x18538067), sizeBytes(300), junk))
        }
    }

    @Test fun throwingReaderGivesEmptyList() {
        val r = ByteReader { _, _ -> throw IllegalStateException("boom") }
        assertEquals(emptyList<Chapter>(), MkvChapters.read(r, 1_000))
    }

    @Test fun seekPositionBeyondFileGivesEmptyList() {
        val file = cat(ebmlHeader, segment(seekHead(5_000_000), info, cluster(10)))
        assertEquals(emptyList<Chapter>(), read(file))
    }

    @Test fun shortReadAtEndOfFileIsHandled() {
        val seekLen = seekHead(0).size
        val pos = (seekLen + info.size).toLong()
        val file = cat(ebmlHeader, segment(seekHead(pos), info, sample))
        val requested = ArrayList<Int>()
        val r = ByteReader { offset, length ->
            requested.add(length)
            reader(file).read(offset, length)
        }
        assertEquals(2, MkvChapters.read(r, file.size.toLong()).size)
        assertTrue(requested.all { it <= 256 * 1024 })
    }
}
