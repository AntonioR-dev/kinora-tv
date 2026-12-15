@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.source.SampleStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Serves a script: a [Format] is a format read, a Long is a sample at that time (payload: its seconds), then end of stream. */
internal class ScriptedSampleStream(private val script: List<Any>) : SampleStream {
    private var index = 0
    override fun isReady() = false
    override fun maybeThrowError() = Unit
    override fun skipData(positionUs: Long) = 0

    override fun readData(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
        val item = script.getOrNull(index)
        val peek = readFlags and SampleStream.FLAG_PEEK != 0
        if (item is Format) {
            formatHolder.format = item
            index++
            return C.RESULT_FORMAT_READ
        }
        if (item == null) {
            buffer.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
            return C.RESULT_BUFFER_READ
        }
        val time = item as Long
        if (readFlags and SampleStream.FLAG_OMIT_SAMPLE_DATA == 0) {
            buffer.ensureSpaceForWrite(1)
            buffer.data!!.put((time / 1_000_000L).toByte())
        }
        buffer.timeUs = time
        buffer.setFlags(C.BUFFER_FLAG_KEY_FRAME)
        if (!peek) index++
        return C.RESULT_BUFFER_READ
    }
}

internal fun cueStream(vararg timesUs: Long, replace: Boolean = false): ScriptedSampleStream {
    val format = Format.Builder()
        .setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES)
        .setCueReplacementBehavior(if (replace) Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE else Format.CUE_REPLACEMENT_BEHAVIOR_MERGE)
        .build()
    return ScriptedSampleStream(listOf<Any>(format) + timesUs.toList())
}

class ReplayableSampleStreamTest {
    private val s = 1_000_000L

    /** Time of the next sample, or null at the end of the stream; format reads are skipped. */
    private fun ReplayableSampleStream.next(flags: Int = 0): Long? {
        while (true) {
            val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
            if (readData(FormatHolder(), buffer, flags) != C.RESULT_BUFFER_READ) continue
            if (buffer.isEndOfStream) return null
            if (flags and SampleStream.FLAG_OMIT_SAMPLE_DATA == 0) {
                val data = buffer.data!!
                assertEquals(1, data.position())
                assertArrayEquals(byteArrayOf((buffer.timeUs / s).toByte()), byteArrayOf(data.get(0)))
            }
            return buffer.timeUs
        }
    }

    private fun read(stream: ReplayableSampleStream, count: Int) = List(count) { stream.next() }

    @Test fun mergeRewindReplaysEverythingThenContinues() {
        val r = ReplayableSampleStream(cueStream(1 * s, 2 * s, 3 * s, 4 * s))
        read(r, 3)
        r.rewind(2 * s)
        assertEquals(listOf(1 * s, 2 * s, 3 * s, 4 * s, null), read(r, 5))
    }

    @Test fun replaceRewindStartsAtTheCueInEffect() {
        val r = ReplayableSampleStream(cueStream(1 * s, 2 * s, 3 * s, replace = true))
        read(r, 3)
        r.rewind(2 * s + 500_000L)
        assertEquals(listOf(2 * s, 3 * s, null), read(r, 3))
        r.rewind(500_000L)
        assertEquals(1 * s, r.next())
    }

    @Test fun peekDoesNotAdvanceOrRecord() {
        val r = ReplayableSampleStream(cueStream(1 * s, 2 * s))
        read(r, 1)
        assertEquals(2 * s, r.next(SampleStream.FLAG_PEEK))
        assertEquals(2 * s, r.next())
        r.rewind(0)
        assertEquals(1 * s, r.next(SampleStream.FLAG_PEEK))
        assertEquals(listOf(1 * s, 2 * s, null), read(r, 3))
    }

    @Test fun omittedDataIsNotRecorded() {
        val r = ReplayableSampleStream(cueStream(1 * s, 2 * s))
        r.readData(FormatHolder(), DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL), 0)
        r.next(SampleStream.FLAG_OMIT_SAMPLE_DATA)
        r.next()
        r.rewind(0)
        assertEquals(listOf(2 * s, null), read(r, 2))
    }

    @Test fun otherFormatsAreNotRecorded() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).build()
        val r = ReplayableSampleStream(ScriptedSampleStream(listOf<Any>(format, 1 * s)))
        read(r, 1)
        r.rewind(0)
        assertEquals(null, r.next())
        assertFalse(r.isCues)
    }

    @Test fun recordsWhenTheQueueDoesNotRepeatItsFormat() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES).build()
        val r = ReplayableSampleStream(ScriptedSampleStream(listOf<Any>(1 * s, 2 * s)), format)
        read(r, 2)
        r.rewind(0)
        assertEquals(listOf(1 * s, 2 * s, null), read(r, 3))
    }

    @Test fun pendingAtOrBefore() {
        val r = ReplayableSampleStream(cueStream(1 * s, 2 * s))
        read(r, 2)
        assertFalse(r.pendingAtOrBefore(10 * s))
        r.rewind(0)
        assertFalse(r.pendingAtOrBefore(s - 1))
        assertTrue(r.pendingAtOrBefore(s))
    }

    @Test fun pruneKeepsTheNewestSampleBeforeTheHorizon() {
        val r = ReplayableSampleStream(cueStream(1 * s, 2 * s, 3 * s, 100 * s))
        read(r, 4)
        r.prune(10 * s + ReplayableSampleStream.KEEP_US)
        r.rewind(0)
        assertEquals(listOf(3 * s, 100 * s, null), read(r, 3))
    }

    @Test fun pruneKeepsTheReplayPosition() {
        val r = ReplayableSampleStream(cueStream(1 * s, 2 * s, 3 * s, 100 * s))
        read(r, 4)
        r.rewind(0)
        read(r, 3)
        r.prune(10 * s + ReplayableSampleStream.KEEP_US)
        assertEquals(listOf(100 * s, null), read(r, 2))
    }

    @Test fun skipDropsAPendingReplay() {
        val r = ReplayableSampleStream(cueStream(1 * s, 2 * s))
        read(r, 2)
        r.rewind(0)
        assertTrue(r.isReady)
        r.skipData(5 * s)
        assertFalse(r.isReady)
        assertEquals(null, r.next())
    }

    @Test fun clearForgetsTheHistory() {
        val r = ReplayableSampleStream(cueStream(1 * s, 2 * s))
        read(r, 2)
        r.clear()
        r.rewind(0)
        assertEquals(null, r.next())
    }
}
