@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** [OffsetTextRenderer] wrapped around a fake [Renderer] (a Proxy that records the calls); no Android needed. */
class OffsetTextRendererTest {
    private class Fake {
        val calls = ArrayList<List<Any?>>()
        var ended = false
        var readToEnd = false
        var final = false
        var state = Renderer.STATE_STARTED

        /** The stream handed to enable / replaceStream; read once per render, like TextRenderer does. */
        var stream: SampleStream? = null
        val read = ArrayList<Long>()
        val renderer: Renderer = Proxy.newProxyInstance(Renderer::class.java.classLoader, arrayOf(Renderer::class.java)) { _, method, args ->
            calls += listOf(method.name) + (args?.toList() ?: emptyList())
            when (method.name) {
                "enable" -> { stream = args!![2] as SampleStream; null }
                "replaceStream" -> { stream = args!![1] as SampleStream; null }
                "getState" -> state
                "render" -> {
                    stream?.let {
                        val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
                        if (it.readData(FormatHolder(), buffer, 0) == C.RESULT_BUFFER_READ && !buffer.isEndOfStream) read += buffer.timeUs
                    }
                    null
                }
                "isEnded" -> ended
                "hasReadStreamToEnd" -> readToEnd
                "isCurrentStreamFinal" -> final
                "getDurationToProgressUs" -> args!![0] as Long
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Long.TYPE -> 0L
                    java.lang.Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 0f
                    else -> null
                }
            }
        } as Renderer
    }

    private fun setOffsetMs(wrapper: OffsetTextRenderer, ms: Int) =
        wrapper.handleMessage(OffsetTextRenderer.MSG_SET_OFFSET, ms * 1000L)

    @Test fun renderShiftsThePosition() {
        val fake = Fake()
        val w = OffsetTextRenderer(fake.renderer)
        setOffsetMs(w, 300)
        w.render(5_000_000L, 77L)
        assertEquals(listOf<Any?>("render", 4_700_000L, 77L), fake.calls.last())
        setOffsetMs(w, -300)
        w.render(5_000_000L, 78L)
        assertEquals(listOf<Any?>("render", 5_300_000L, 78L), fake.calls.last())
    }

    @Test fun resetPositionAndDurationToProgressAreShifted() {
        val fake = Fake()
        val w = OffsetTextRenderer(fake.renderer)
        setOffsetMs(w, 1_000)
        w.resetPosition(10_000_000L, true)
        assertEquals(listOf<Any?>("resetPosition", 9_000_000L, true), fake.calls.last())
        assertEquals(9_000_000L, w.getDurationToProgressUs(10_000_000L, 5L))
        assertEquals(listOf<Any?>("getDurationToProgressUs", 9_000_000L, 5L), fake.calls.last())
    }

    @Test fun noOffsetByDefault() {
        val fake = Fake()
        OffsetTextRenderer(fake.renderer).render(5_000_000L, 1L)
        assertEquals(listOf<Any?>("render", 5_000_000L, 1L), fake.calls.last())
    }

    @Test fun otherMessagesArePassedOn() {
        val fake = Fake()
        val w = OffsetTextRenderer(fake.renderer)
        w.handleMessage(Renderer.MSG_SET_VOLUME, 0.5f)
        assertEquals(listOf<Any?>("handleMessage", Renderer.MSG_SET_VOLUME, 0.5f), fake.calls.last())
        // The offset message is consumed here.
        val before = fake.calls.size
        setOffsetMs(w, 200)
        assertEquals(before, fake.calls.size)
    }

    @Test fun isEndedWhenInnerEndedOrStreamFinalAndRead() {
        val fake = Fake()
        val w = OffsetTextRenderer(fake.renderer)
        assertFalse(w.isEnded())
        fake.readToEnd = true
        assertFalse(w.isEnded())
        fake.final = true
        assertTrue(w.isEnded())
        // Same with no delay and with a negative one.
        setOffsetMs(w, -500)
        assertTrue(w.isEnded())
        fake.readToEnd = false
        fake.final = false
        fake.ended = true
        assertTrue(w.isEnded())
    }

    private fun enabled(fake: Fake, upstream: SampleStream): OffsetTextRenderer {
        val w = OffsetTextRenderer(fake.renderer)
        w.enable(RendererConfiguration.DEFAULT, arrayOf(), upstream, 0L, false, true, 0L, 0L, MediaSource.MediaPeriodId(Any()))
        return w
    }

    /** Renders until the format and the samples at 1, 2 and 3 s have been read. */
    private fun readThree(fake: Fake, w: OffsetTextRenderer) {
        repeat(4) { w.render(3_500_000L, 0L) }
        assertEquals(listOf(1_000_000L, 2_000_000L, 3_000_000L), fake.read)
        fake.read.clear()
        fake.calls.clear()
    }

    private fun resets(fake: Fake) = fake.calls.filter { it[0] == "resetPosition" }

    @Test fun innerGetsTheWrapperAndThePlayerSeesTheOriginalStream() {
        val fake = Fake()
        val upstream = cueStream(1_000_000L)
        val w = enabled(fake, upstream)
        assertTrue(fake.stream is ReplayableSampleStream)
        assertSame(upstream, w.stream)
    }

    @Test fun anOffsetChangeResetsTheInnerRendererAndReplaysTheCues() {
        val fake = Fake()
        val w = enabled(fake, cueStream(1_000_000L, 2_000_000L, 3_000_000L))
        readThree(fake, w)
        setOffsetMs(w, 1_000)
        w.render(3_500_000L, 9L)
        assertEquals(listOf(listOf<Any?>("resetPosition", 2_500_000L, true)), resets(fake))
        // Up to the shifted position in the resync, then the next one in the normal render.
        assertEquals(listOf(1_000_000L, 2_000_000L, 3_000_000L), fake.read)
    }

    @Test fun severalChangesBetweenRendersCostOneResync() {
        val fake = Fake()
        val w = enabled(fake, cueStream(1_000_000L, 2_000_000L, 3_000_000L))
        readThree(fake, w)
        setOffsetMs(w, 100)
        setOffsetMs(w, 200)
        setOffsetMs(w, 300)
        w.render(3_500_000L, 9L)
        w.render(3_500_000L, 10L)
        assertEquals(1, resets(fake).size)
    }

    @Test fun aFinalStreamStaysFinalAfterAResync() {
        val fake = Fake()
        val w = enabled(fake, cueStream(1_000_000L, 2_000_000L, 3_000_000L))
        readThree(fake, w)
        fake.final = true
        setOffsetMs(w, 1_000)
        w.render(3_500_000L, 9L)
        val names = fake.calls.map { it[0] }
        assertTrue(names.indexOf("setCurrentStreamFinal") > names.indexOf("resetPosition"))
    }

    @Test fun noResyncWhenDisabledOrWithoutParsedCues() {
        val fake = Fake()
        val w = enabled(fake, cueStream(1_000_000L, 2_000_000L, 3_000_000L))
        readThree(fake, w)
        fake.state = Renderer.STATE_DISABLED
        setOffsetMs(w, 1_000)
        w.render(3_500_000L, 9L)
        assertEquals(0, resets(fake).size)

        val other = Fake()
        val o = enabled(other, ScriptedSampleStream(listOf(Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).build(), 1_000_000L)))
        repeat(2) { o.render(3_500_000L, 0L) }
        setOffsetMs(o, 1_000)
        o.render(3_500_000L, 9L)
        assertEquals(0, resets(other).size)
    }

    @Test fun aSeekForgetsTheHistory() {
        val fake = Fake()
        val w = enabled(fake, cueStream(1_000_000L, 2_000_000L, 3_000_000L))
        readThree(fake, w)
        w.resetPosition(3_500_000L, false)
        assertEquals(listOf(listOf<Any?>("resetPosition", 3_500_000L, false)), resets(fake))
        setOffsetMs(w, 1_000)
        w.render(3_500_000L, 9L)
        assertEquals(emptyList<Long>(), fake.read)
    }

    @Test fun aReplacedStreamStartsWithoutHistory() {
        val fake = Fake()
        val w = enabled(fake, cueStream(1_000_000L, 2_000_000L, 3_000_000L))
        readThree(fake, w)
        val next = cueStream(9_000_000L)
        w.replaceStream(arrayOf(), next, 0L, 0L, MediaSource.MediaPeriodId(Any()))
        assertSame(next, w.stream)
        repeat(2) { w.render(9_500_000L, 0L) }
        assertEquals(listOf(9_000_000L), fake.read)
    }
}
