@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.text.TextOutput
import java.util.ArrayList

/**
 * Text renderer wrapper that shows the cues shifted in time by a delay: it hands the inner renderer
 * a playback position moved by the offset. [MSG_SET_OFFSET] (payload: Long, microseconds; positive = subtitles
 * appear later) changes it live without a seek. Enabling and stream replacement are not shifted.
 *
 * The inner renderer assumes time only moves forward, and a new offset makes it jump: on every change it is reset
 * and fed again the recent cues from a [ReplayableSampleStream], so the right cue shows even while paused.
 */
internal class OffsetTextRenderer(inner: Renderer) : ForwardingRenderer(inner) {
    // Written by handleMessage and read by render: volatile in case the message is delivered on another thread.
    @Volatile private var offsetUs = 0L

    /** Offset the inner renderer is in sync with. */
    private var appliedOffsetUs = 0L
    private var stream: ReplayableSampleStream? = null

    /** Renderer time minus raw stream time. */
    private var streamOffsetUs = 0L

    @Throws(ExoPlaybackException::class)
    override fun enable(
        configuration: RendererConfiguration,
        formats: Array<out Format>,
        stream: SampleStream,
        positionUs: Long,
        joining: Boolean,
        mayRenderStartOfStream: Boolean,
        startPositionUs: Long,
        offsetUs: Long,
        mediaPeriodId: MediaSource.MediaPeriodId,
    ) {
        val wrapped = ReplayableSampleStream(stream, formats.firstOrNull())
        this.stream = wrapped
        streamOffsetUs = offsetUs
        appliedOffsetUs = this.offsetUs
        super.enable(configuration, formats, wrapped, positionUs, joining, mayRenderStartOfStream, startPositionUs, offsetUs, mediaPeriodId)
    }

    @Throws(ExoPlaybackException::class)
    override fun replaceStream(
        formats: Array<out Format>,
        stream: SampleStream,
        startPositionUs: Long,
        offsetUs: Long,
        mediaPeriodId: MediaSource.MediaPeriodId,
    ) {
        val wrapped = ReplayableSampleStream(stream, formats.firstOrNull())
        this.stream = wrapped
        streamOffsetUs = offsetUs
        super.replaceStream(formats, wrapped, startPositionUs, offsetUs, mediaPeriodId)
    }

    // The player compares this with the stream it handed over, by identity.
    override fun getStream(): SampleStream? = stream?.upstream ?: super.getStream()

    override fun disable() {
        stream = null
        super.disable()
    }

    override fun reset() {
        stream = null
        super.reset()
    }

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
        val offset = offsetUs
        val shifted = SubtitleDelayRules.shiftUs(positionUs, (offset / 1000L).toInt())
        if (offset != appliedOffsetUs) {
            appliedOffsetUs = offset
            resync(shifted, elapsedRealtimeUs)
        }
        super.render(shifted, elapsedRealtimeUs)
        stream?.prune(positionUs - streamOffsetUs)
    }

    /** Resets the inner renderer at [positionUs] and replays the cues up to it. Several offset changes between two renders cost one resync. */
    private fun resync(positionUs: Long, elapsedRealtimeUs: Long) {
        val replay = stream ?: return
        if (!replay.isCues || state == Renderer.STATE_DISABLED) return
        val wasFinal = isCurrentStreamFinal
        replay.rewind(positionUs - streamOffsetUs)
        // "Reset to a key frame": with false the inner renderer would skip samples of the live stream.
        super.resetPosition(positionUs, true)
        if (wasFinal) setCurrentStreamFinal()
        // The inner renderer reads one sample per render.
        var renders = 0
        while (renders++ < MAX_REPLAY_RENDERS && replay.pendingAtOrBefore(positionUs - streamOffsetUs)) {
            super.render(positionUs, elapsedRealtimeUs)
        }
    }

    @Throws(ExoPlaybackException::class)
    override fun resetPosition(positionUs: Long, sampleStreamIsResetToKeyFrame: Boolean) {
        // A seek: the stream is repositioned, what was read before is no longer contiguous with it.
        stream?.clear()
        appliedOffsetUs = offsetUs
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
        private const val MAX_REPLAY_RENDERS = 256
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
