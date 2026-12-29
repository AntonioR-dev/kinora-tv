package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.segments.CreditsMark
import it.homecinema.tv.segments.Segments
import it.homecinema.tv.segments.SkipKind
import it.homecinema.tv.segments.SkipRange
import it.homecinema.tv.source.JellyfinSource
import kotlin.coroutines.cancellation.CancellationException

/** The segments the server has marked in a file. It has them only if a segment provider plugin is installed. */
class JellyfinSegmentReader(private val server: JellyfinGet) {
    /**
     * Those of the version [versionId]: intro and recap as skip ranges, outro as the end credits. Empty if the server
     * has none or no longer shows the file; null if it could not be asked. Types are not filtered in the request.
     */
    suspend fun read(source: JellyfinSource, versionId: String): Segments? = try {
        val response = server.get(source, listOf("MediaSegments", versionId), emptyMap())
        if (response.code == 404) {
            Segments()
        } else {
            segmentsOf(response.decoded(JellyfinSegments.serializer()).items)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun segmentsOf(items: List<JellyfinSegment>): Segments {
        val skips = ArrayList<SkipRange>()
        val credits = ArrayList<CreditsMark>()
        for (item in items) {
            // Checked in ticks: a small negative start would become 0 in milliseconds.
            val start = item.startTicks ?: continue
            val end = item.endTicks ?: continue
            if (start < 0 || end <= start) continue
            val startMs = start / TICKS_PER_MS
            val endMs = end / TICKS_PER_MS
            when (item.type) {
                "Intro" -> skips += SkipRange(SkipKind.INTRO, startMs, endMs)
                "Recap" -> skips += SkipRange(SkipKind.RECAP, startMs, endMs)
                "Outro" -> credits += CreditsMark(startMs, endMs)
            }
        }
        return Segments(skips, credits)
    }

    private companion object {
        const val TICKS_PER_MS = 10_000L
    }
}
