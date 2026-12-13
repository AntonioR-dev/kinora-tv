package it.homecinema.tv.ui.catalog

/** Watch state of one local episode, for [UpNext]. Season 0 = Specials. */
internal data class EpisodeState(val season: Int, val watchedAtMs: Long?, val progressAtMs: Long?)

/** Result of [UpNext.pick]: [index] in the episode list, [atMs] = time of the event that placed it. */
internal sealed interface UpNextPick {
    val index: Int
    val atMs: Long

    /** Continue an episode that has progress. */
    data class Resume(override val index: Int, override val atMs: Long) : UpNextPick

    /** Suggest an episode that was never started, after a finished one. */
    data class Next(override val index: Int, override val atMs: Long) : UpNextPick
}

/** Pure "what to watch next" rules for one show; see docs/UI_DESIGN.md "Next episode in Continue watching". */
internal object UpNext {
    /**
     * [episodes] are in local order (seasons ascending, specials last). Looks at the most recent event: progress
     * newer than (or without) any watched episode resumes it; a newer watched regular episode suggests the first
     * unwatched one after it (or resumes that one if it has progress); null when nothing applies (finale watched).
     * Ties on the time take the episode furthest along.
     */
    fun pick(episodes: List<EpisodeState>): UpNextPick? {
        var progIdx = -1
        var progAt = Long.MIN_VALUE
        var watchedIdx = -1
        var watchedAt = Long.MIN_VALUE
        episodes.forEachIndexed { i, e ->
            e.progressAtMs?.let { if (it >= progAt) { progAt = it; progIdx = i } }
            if (e.season >= 1) e.watchedAtMs?.let { if (it >= watchedAt) { watchedAt = it; watchedIdx = i } }
        }
        if (progIdx < 0 && watchedIdx < 0) return null
        if (watchedIdx < 0 || (progIdx >= 0 && progAt >= watchedAt)) return UpNextPick.Resume(progIdx, progAt)
        val next = nextUnwatchedAfter(episodes, watchedIdx) ?: return null
        return if (episodes[next].progressAtMs != null) UpNextPick.Resume(next, watchedAt) else UpNextPick.Next(next, watchedAt)
    }

    /** First index after [index] in a regular season (>= 1) that is not watched; never goes into Specials. */
    fun nextUnwatchedAfter(episodes: List<EpisodeState>, index: Int): Int? {
        for (i in index + 1 until episodes.size) {
            val e = episodes[i]
            if (e.season >= 1 && e.watchedAtMs == null) return i
        }
        return null
    }
}
