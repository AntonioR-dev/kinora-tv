package it.homecinema.tv.segments

/** Where the ranges or the credits in use came from. */
enum class SegmentSource(val label: String) { SERVER("server"), DB("db"), CHAPTER("chapter"), NONE("none") }

/** What the player acts on, and where each part came from. */
data class MixedSegments(
    val ranges: List<SkipRange>,
    val credits: EndCredits?,
    val creditsSource: SegmentSource,
    val introSource: SegmentSource,
    val recapSource: SegmentSource,
)

/**
 * What is known so far about one playback, one field for each answer, set as it arrives. One instance for each
 * playback: nothing of an episode must reach another.
 */
class SegmentMix {
    var chapterRanges: List<SkipRange> = emptyList()
    var chapterCredits: CreditsMark? = null
    var server: Segments = Segments()
    var online: Segments = Segments()

    fun result(durationMs: Long, skipsIntros: Boolean): MixedSegments {
        val ranges = offeredSkips(skipsIntros, SkipRanges.merge(chapterRanges, server.skips, online.skips, durationMs))
        // By the order of merge, not by comparing ranges: a recap may have been trimmed.
        fun sourceOf(kind: SkipKind): SegmentSource {
            fun has(list: List<SkipRange>) = list.any { it.kind == kind && SkipRanges.valid(it, durationMs) }
            return when {
                ranges.none { it.kind == kind } -> SegmentSource.NONE
                has(chapterRanges) -> SegmentSource.CHAPTER
                has(server.skips) -> SegmentSource.SERVER
                else -> SegmentSource.DB
            }
        }
        val credits = CreditsRules.pick(server.credits, online.credits, chapterCredits, durationMs)
        val creditsSource = when {
            credits == null -> SegmentSource.NONE
            CreditsRules.pick(server.credits, null, durationMs) != null -> SegmentSource.SERVER
            CreditsRules.pick(online.credits, null, durationMs) != null -> SegmentSource.DB
            else -> SegmentSource.CHAPTER
        }
        return MixedSegments(ranges, credits, creditsSource, sourceOf(SkipKind.INTRO), sourceOf(SkipKind.RECAP))
    }
}
