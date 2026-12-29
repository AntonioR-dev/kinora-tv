package it.homecinema.tv.segments

import kotlin.math.abs

/**
 * The end credits the player acts on: the card follows [startMs]; [switchEarly] says whether the next episode may
 * also start before the file ends.
 */
data class EndCredits(val startMs: Long, val switchEarly: Boolean)

/** Choosing and checking the end credits of an episode. Pure functions, times in milliseconds. */
object CreditsRules {
    /** The "Next episode" card waits this long after the credits start. */
    const val CARD_DELAY_MS = 5_000L

    private const val MAX_BEFORE_END_MS = 15 * 60_000L
    private const val MIN_AFTER_CARD_MS = 3_000L
    private const val END_TOLERANCE_MS = 2_000L
    private const val POST_CREDITS_MS = 20_000L
    private const val OPEN_END_TRUSTED_MS = 4 * 60_000L
    private const val AGREEMENT_MS = 30_000L

    private const val CHAPTER_WINDOW_MS = 10 * 60_000L
    private const val CHAPTER_MAX_MS = 5 * 60_000L
    private const val CHAPTER_MAX_AFTER_MS = 3 * 60_000L

    /**
     * The last plausible database mark if there is one, else the chapter mark. This is the reverse of intro and
     * recap, where the chapters win: a database entry says "credits" explicitly, while an ending chapter is only
     * guessed from its title, and words such as "Finale" can name the last scene of the story.
     *
     * [EndCredits.switchEarly] is decided here and nowhere else. No early switch with a scene after the credits,
     * nor on a database mark without an end that is more than 4 minutes long (nothing says the story is over)
     * unless the chapters mark about the same start.
     */
    fun pick(online: List<CreditsMark>, chapter: CreditsMark?, durationMs: Long): EndCredits? {
        val fromChapter = chapter?.let { plausible(it, durationMs) }
        val fromDb = online.sortedBy { it.startMs }.asReversed().firstNotNullOfOrNull { plausible(it, durationMs) }
        if (fromDb == null) {
            return fromChapter?.let { EndCredits(it.startMs, !hasPostCreditsScene(it, durationMs)) }
        }
        val switchEarly = when {
            fromDb.endMs != null -> !hasPostCreditsScene(fromDb, durationMs)
            durationMs - fromDb.startMs <= OPEN_END_TRUSTED_MS -> true
            else -> fromChapter != null && abs(fromChapter.startMs - fromDb.startMs) <= AGREEMENT_MS &&
                !hasPostCreditsScene(fromChapter, durationMs)
        }
        return EndCredits(fromDb.startMs, switchEarly)
    }

    /**
     * As above, with the marks of the file's server first: a plausible one wins over the database and the chapters,
     * and is judged on its own. The lists are not joined, or a later database mark would win.
     */
    fun pick(server: List<CreditsMark>, online: List<CreditsMark>, chapter: CreditsMark?, durationMs: Long): EndCredits? =
        pick(server, null, durationMs) ?: pick(online, chapter, durationMs)

    /**
     * [mark] with its end clamped to the file, or null if it cannot be right: it must start in the second half
     * and in the last 15 minutes, early enough for the card to show for a while.
     */
    fun plausible(mark: CreditsMark, durationMs: Long): CreditsMark? {
        if (durationMs <= 0) return null
        val start = mark.startMs
        if (start < durationMs / 2 || durationMs - start > MAX_BEFORE_END_MS) return null
        if (start + CARD_DELAY_MS >= durationMs - MIN_AFTER_CARD_MS) return null
        val end = mark.endMs ?: return mark
        if (end <= start || end > durationMs + END_TOLERANCE_MS) return null
        return CreditsMark(start, minOf(end, durationMs))
    }

    /** The story goes on after the credits: the episode must not be left before the end. */
    fun hasPostCreditsScene(mark: CreditsMark, durationMs: Long): Boolean {
        val end = mark.endMs ?: return false
        return durationMs - end > POST_CREDITS_MS
    }

    /** The last chapter that is named like end credits and is placed and sized like them. */
    fun fromChapters(chapters: List<Chapter>, durationMs: Long): CreditsMark? {
        if (durationMs <= 0) return null
        val sorted = chapters.sortedBy { it.startMs }
        for (i in sorted.indices.reversed()) {
            val c = sorted[i]
            val end = c.endMs ?: durationMs
            val length = end - c.startMs
            if (c.startMs < durationMs / 2 || durationMs - c.startMs > CHAPTER_WINDOW_MS) continue
            if (length <= 0 || length > CHAPTER_MAX_MS || durationMs - end > CHAPTER_MAX_AFTER_MS) continue
            if (ChapterNames.isEnding(c.name, i == sorted.lastIndex, length)) return CreditsMark(c.startMs, c.endMs)
        }
        return null
    }
}
