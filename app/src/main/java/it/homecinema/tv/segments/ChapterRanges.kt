package it.homecinema.tv.segments

/** Turns named chapters into skip ranges. Sanity limits are applied later by [SkipRanges.merge]. */
object ChapterRanges {
    fun from(chapters: List<Chapter>, durationMs: Long): List<SkipRange> =
        chapters.mapNotNull { c ->
            val kind = ChapterNames.kindOf(c.name) ?: return@mapNotNull null
            val end = c.endMs ?: durationMs
            if (end <= c.startMs) null else SkipRange(kind, c.startMs, end)
        }
}

/** The ranges the player may offer to skip: none where [it.homecinema.tv.source.PlayableMedia.skipsIntros] is false. */
fun offeredSkips(skipsIntros: Boolean, ranges: List<SkipRange>): List<SkipRange> =
    if (skipsIntros) ranges else emptyList()
