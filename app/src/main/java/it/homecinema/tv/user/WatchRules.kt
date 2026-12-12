package it.homecinema.tv.user

import it.homecinema.tv.user.model.Progress

/** Pure rules on progress and "watched". */
object WatchRules {
    /** Below this position the progress is not saved. */
    const val MIN_PROGRESS_MS = 120_000L

    /** From this fraction upwards the item is watched and the progress is removed. */
    const val WATCHED_RATIO = 0.90

    sealed interface Outcome {
        /** No change. */
        data object Ignore : Outcome
        /** Mark as watched and remove the progress. */
        data object Watched : Outcome
        /** Save the progress at [positionMs]. */
        data class Keep(val positionMs: Long) : Outcome
    }

    /**
     * With a known duration (> 0) the 90% threshold applies first, so even a video shorter than 2 minutes
     * watched to the end becomes "watched". Then: below 2 minutes it is ignored; with a duration ≤ 0 the
     * position is kept without a percentage.
     */
    fun onPosition(positionMs: Long, durationMs: Long): Outcome {
        if (positionMs <= 0L) return Outcome.Ignore
        // Integer comparison (pos/dur ≥ 9/10) so it does not depend on Double rounding at the boundary.
        if (durationMs > 0L && positionMs * 10 >= durationMs * 9) return Outcome.Watched
        if (positionMs < MIN_PROGRESS_MS) return Outcome.Ignore
        return Outcome.Keep(positionMs)
    }

    /** Fraction watched between 0 and 1; null if the duration is unknown (≤ 0). */
    fun fraction(p: Progress): Float? {
        if (p.durationMs <= 0L) return null
        return (p.positionMs.toDouble() / p.durationMs).coerceIn(0.0, 1.0).toFloat()
    }
}
