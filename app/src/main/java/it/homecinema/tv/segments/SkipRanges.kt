package it.homecinema.tv.segments

import it.homecinema.tv.ui.player.NextUpRules

/** Validation and merging of skip ranges from chapters and from an online database. Pure functions. */
object SkipRanges {
    const val MIN_MS = 10_000L
    const val MAX_MS = 300_000L
    const val MAX_END_FRACTION = 0.85

    /**
     * Sane for a file [durationMs] long: known duration, inside the file, 10 s to 5 min long, ending before
     * 85% of the file and outside the "Next episode" window. An unknown duration (negative) is never valid.
     */
    fun valid(r: SkipRange, durationMs: Long): Boolean {
        if (durationMs <= 0) return false
        if (r.startMs < 0 || r.endMs > durationMs) return false
        val length = r.endMs - r.startMs
        if (length < MIN_MS || length > MAX_MS) return false
        if (r.endMs > MAX_END_FRACTION * durationMs) return false
        return !NextUpRules.armed(r.endMs, durationMs)
    }

    /**
     * Valid ranges from the three sources, sorted by start. Per kind the first valid one wins, in this order:
     * chapters (they describe this exact file), the file's server, the online database. An intro and a recap never
     * overlap: the recap is trimmed, or dropped if less than [MIN_MS] is left. Unknown duration gives an empty list.
     */
    fun merge(
        chapters: List<SkipRange>,
        server: List<SkipRange>,
        online: List<SkipRange>,
        durationMs: Long,
    ): List<SkipRange> {
        if (durationMs <= 0) return emptyList()
        fun pick(kind: SkipKind): SkipRange? =
            chapters.firstOrNull { it.kind == kind && valid(it, durationMs) }
                ?: server.firstOrNull { it.kind == kind && valid(it, durationMs) }
                ?: online.firstOrNull { it.kind == kind && valid(it, durationMs) }

        val intro = pick(SkipKind.INTRO)
        var recap = pick(SkipKind.RECAP)
        if (intro != null && recap != null && recap.startMs < intro.endMs && intro.startMs < recap.endMs) {
            recap = if (recap.startMs < intro.startMs) {
                recap.copy(endMs = intro.startMs)
            } else {
                recap.copy(startMs = intro.endMs)
            }.takeIf { it.endMs - it.startMs >= MIN_MS }
        }
        return listOfNotNull(intro, recap).sortedBy { it.startMs }
    }
}
