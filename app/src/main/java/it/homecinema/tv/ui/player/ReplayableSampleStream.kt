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

/**
 * Text sample stream that remembers the recent cue samples it delivered, so they can be read again.
 * Media3's text renderer assumes time only moves forward and discards the cues it has passed; when the
 * subtitle delay changes, [OffsetTextRenderer] resets it and [rewind]s this stream, without a player seek.
 *
 * Only samples parsed during extraction ([MimeTypes.APPLICATION_MEDIA3_CUES]) are kept. Times are raw stream times.
 * Used on the playback thread only.
 */
internal class ReplayableSampleStream(val upstream: SampleStream, format: Format? = null) : SampleStream {
    private class Sample(val timeUs: Long, val keyFrame: Boolean, val bytes: ByteArray)

    private val history = ArrayList<Sample>()

    /** Index of the next sample to replay; equal to the history size when reading from [upstream]. */
    private var cursor = 0

    var isCues = false
        private set

    /** Each sample replaces the previous one (PGS) instead of merging with it (SRT). */
    private var replace = false

    // A sample queue that is selected again does not deliver its format a second time.
    init {
        format?.let(::onFormat)
    }

    override fun isReady(): Boolean = cursor < history.size || upstream.isReady

    override fun maybeThrowError() = upstream.maybeThrowError()

    override fun readData(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
        val peek = readFlags and SampleStream.FLAG_PEEK != 0
        val omitData = readFlags and SampleStream.FLAG_OMIT_SAMPLE_DATA != 0
        if (cursor < history.size && readFlags and SampleStream.FLAG_REQUIRE_FORMAT == 0) {
            val sample = history[cursor]
            if (!omitData) {
                buffer.ensureSpaceForWrite(sample.bytes.size)
                buffer.data!!.put(sample.bytes)
            }
            buffer.timeUs = sample.timeUs
            buffer.setFlags(if (sample.keyFrame) C.BUFFER_FLAG_KEY_FRAME else 0)
            if (!peek) cursor++
            return C.RESULT_BUFFER_READ
        }
        val result = upstream.readData(formatHolder, buffer, readFlags)
        when (result) {
            C.RESULT_FORMAT_READ -> formatHolder.format?.let(::onFormat)
            C.RESULT_BUFFER_READ -> {
                val data = buffer.data
                if (isCues && !peek && !omitData && !buffer.isEndOfStream && data != null) {
                    val copy = ByteArray(data.position())
                    data.duplicate().apply { flip() }.get(copy)
                    history += Sample(buffer.timeUs, buffer.isKeyFrame, copy)
                    cursor = history.size
                }
            }
        }
        return result
    }

    override fun skipData(positionUs: Long): Int {
        cursor = history.size
        return upstream.skipData(positionUs)
    }

    private fun onFormat(format: Format) {
        isCues = format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES
        replace = format.cueReplacementBehavior == Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE
    }

    /** Makes the next reads replay what is needed to show the cues of [timeUs]. */
    fun rewind(timeUs: Long) {
        cursor = if (replace) history.indexOfLast { it.timeUs <= timeUs }.coerceAtLeast(0) else 0
    }

    /** A sample starting at or before [timeUs] is still waiting to be replayed. */
    fun pendingAtOrBefore(timeUs: Long): Boolean = cursor < history.size && history[cursor].timeUs <= timeUs

    /** Forgets samples too old to matter at [playbackTimeUs] (unshifted), keeping the newest one before the horizon. */
    fun prune(playbackTimeUs: Long) {
        val horizon = playbackTimeUs - KEEP_US
        var drop = 0
        while (history.size - drop >= 2 && history[drop + 1].timeUs <= horizon) drop++
        if (drop == 0) return
        history.subList(0, drop).clear()
        cursor = (cursor - drop).coerceAtLeast(0)
    }

    fun clear() {
        history.clear()
        cursor = 0
    }

    companion object {
        /** Largest delay plus an allowance for a long cue. */
        const val KEEP_US = (SubtitleDelayRules.MAX_MS + 30_000) * 1000L
    }
}
