package it.homecinema.tv.segments

import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType

enum class SkipKind { INTRO, RECAP }

/** A skippable stretch of an episode, in player milliseconds. */
data class SkipRange(val kind: SkipKind, val startMs: Long, val endMs: Long)

/**
 * Where the end credits are, in player milliseconds; [endMs] null = to the end of the file. Deliberately not a
 * [SkipKind]: credits never get a skip pill, they only bring up the "Next episode" card.
 */
data class CreditsMark(val startMs: Long, val endMs: Long?)

/** What is known about one episode: the skippable ranges and the stretches marked as end credits. */
data class Segments(val skips: List<SkipRange> = emptyList(), val credits: List<CreditsMark> = emptyList())

/** What an online segment database is asked for: the show's TMDb id plus season and episode numbers. */
data class SegmentQuery(val tmdbId: Int, val season: Int, val episode: Int) {
    companion object {
        /**
         * Null unless [ref] is an episode with show id, season and episode all known. Specials (season 0) are
         * refused too: their numbering rarely matches the online databases.
         */
        fun of(ref: MediaRef): SegmentQuery? {
            if (ref.type != UserMediaType.EPISODE) return null
            val tmdbId = ref.tmdbId ?: return null
            val season = ref.season ?: return null
            val episode = ref.episode ?: return null
            if (season < 1 || episode < 1) return null
            return SegmentQuery(tmdbId, season, episode)
        }
    }
}
