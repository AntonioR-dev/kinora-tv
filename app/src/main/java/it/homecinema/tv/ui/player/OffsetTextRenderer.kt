@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import java.util.ArrayList

/**
 * Text renderer wrapper that shows the cues shifted in time by a delay: it hands the inner renderer
 * a playback position moved by the offset. [MSG_SET_OFFSET] (payload: Long, microseconds; positive = subtitles
 * appear later) changes it live without a seek. Enabling and stream replacement are not shifted.
 */
internal class OffsetTextRenderer(inner: Renderer) : ForwardingRenderer(inner) {
    // Written by handleMessage and read by render: volatile in case the message is delivered on another thread.
    @Volatile private var offsetUs = 0L

    @Throws(ExoPlaybackException::class)
    override fun handleMessage(messageType: Int, message: Any?) {
        if (messageType == MSG_SET_OFFSET) {
            offsetUs = (message as? Long) ?: 0L
        } else {
            super.handleMessage(messageType, message)
        }
    }

    @Throws(ExoPlaybackException::class)
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        super.render(SubtitleDelayRules.shiftUs(positionUs, offsetMs()), elapsedRealtimeUs)
    }

    @Throws(ExoPlaybackException::class)
    override fun resetPosition(positionUs: Long, sampleStreamIsResetToKeyFrame: Boolean) {
        super.resetPosition(SubtitleDelayRules.shiftUs(positionUs, offsetMs()), sampleStreamIsResetToKeyFrame)
    }

    override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long): Long =
        super.getDurationToProgressUs(SubtitleDelayRules.shiftUs(positionUs, offsetMs()), elapsedRealtimeUs)

    /**
     * Media3 only calls setFinalStreamEndPositionUs on renderers that are `instanceof TextRenderer`, and the wrapper is not:
     * the inner renderer would only end after its last cue ends, which can be past the end of the video (ENDED late or
     * never, blocking the next-episode switch). Once its stream is read to the end and final, it counts as ended.
     */
    override fun isEnded(): Boolean = super.isEnded() || (hasReadStreamToEnd() && isCurrentStreamFinal())

    // Whole milliseconds are enough (delays are in steps of 100 ms); the exact microsecond value is kept in offsetUs.
    private fun offsetMs(): Int = (offsetUs / 1000L).toInt()

    companion object {
        const val MSG_SET_OFFSET = Renderer.MSG_CUSTOM_BASE + 1
    }
}

/** DefaultRenderersFactory whose text renderers are wrapped in [OffsetTextRenderer]; they are kept in [textRenderers]. */
class KinoraRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    internal val textRenderers = ArrayList<OffsetTextRenderer>()

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        val inner = ArrayList<Renderer>()
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, inner)
        for (renderer in inner) {
            val wrapped = OffsetTextRenderer(renderer)
            textRenderers += wrapped
            out += wrapped
        }
    }
}
