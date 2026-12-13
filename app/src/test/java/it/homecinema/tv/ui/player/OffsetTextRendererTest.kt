@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val renderer: Renderer = Proxy.newProxyInstance(Renderer::class.java.classLoader, arrayOf(Renderer::class.java)) { _, method, args ->
            calls += listOf(method.name) + (args?.toList() ?: emptyList())
            when (method.name) {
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
}
