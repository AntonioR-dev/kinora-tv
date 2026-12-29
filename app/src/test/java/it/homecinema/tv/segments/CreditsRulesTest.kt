package it.homecinema.tv.segments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreditsRulesTest {
    private val min = 60_000L
    private val dur = 45 * min

    private fun ok(start: Long, end: Long? = null, d: Long = dur) = CreditsRules.plausible(CreditsMark(start, end), d)

    @Test fun startMustBeInTheSecondHalfAndNearTheEnd() {
        val short = 20 * min
        assertEquals(CreditsMark(10 * min, null), ok(10 * min, d = short))
        assertNull(ok(10 * min - 1, d = short))
        assertEquals(CreditsMark(dur - 15 * min, null), ok(dur - 15 * min))
        assertNull(ok(dur - 15 * min - 1))
        assertNull(ok(dur - 2 * min, d = 0))
        assertNull(ok(dur - 2 * min, d = -1))
    }

    @Test fun cardMustHaveTimeToShow() {
        assertNull(ok(dur - 8_000))
        assertEquals(CreditsMark(dur - 8_001, null), ok(dur - 8_001))
    }

    @Test fun endIsCheckedAndClamped() {
        val start = dur - 2 * min
        assertEquals(CreditsMark(start, dur - 1), ok(start, dur - 1))
        assertEquals(CreditsMark(start, dur), ok(start, dur + 2_000))
        assertNull(ok(start, dur + 2_001))
        assertNull(ok(start, start))
    }

    private fun pick(db: CreditsMark?, chapter: CreditsMark? = null) = CreditsRules.pick(listOfNotNull(db), chapter, dur)

    @Test fun databaseWinsAndChapterIsTheFallback() {
        val db = CreditsMark(dur - 2 * min, null)
        val chapter = CreditsMark(dur - 3 * min, null)
        assertEquals(EndCredits(db.startMs, true), pick(db, chapter))
        assertEquals(EndCredits(chapter.startMs, true), pick(null, chapter))
        assertEquals(EndCredits(chapter.startMs, true), pick(CreditsMark(1_000, null), chapter))
        assertNull(pick(null))
    }

    @Test fun lastPlausibleDatabaseEntryWins() {
        val first = CreditsMark(dur - 6 * min, dur - 5 * min)
        val last = CreditsMark(dur - 2 * min, null)
        val implausible = CreditsMark(dur - 2_000, null)
        assertEquals(EndCredits(last.startMs, true), CreditsRules.pick(listOf(first, last, implausible), null, dur))
        assertEquals(EndCredits(last.startMs, true), CreditsRules.pick(listOf(last, first), null, dur))
    }

    @Test fun openEndedDatabaseMarkFarFromTheEndNeedsAChapterToSwitchEarly() {
        val near = CreditsMark(dur - 4 * min, null)
        val far = CreditsMark(dur - 4 * min - 1, null)
        assertEquals(EndCredits(near.startMs, true), pick(near))
        assertEquals(EndCredits(far.startMs, false), pick(far))
        for (offset in listOf(-30_000L, 30_000L)) {
            assertEquals(EndCredits(far.startMs, true), pick(far, CreditsMark(far.startMs + offset, null)))
        }
        for (offset in listOf(-30_001L, 30_001L)) {
            assertEquals(EndCredits(far.startMs, false), pick(far, CreditsMark(far.startMs + offset, null)))
        }
        // The agreeing chapter says the story goes on afterwards.
        assertEquals(EndCredits(far.startMs, false), pick(far, CreditsMark(far.startMs, dur - min)))
    }

    @Test fun sceneAfterTheCreditsForbidsTheEarlySwitch() {
        val scene = CreditsMark(dur - 3 * min, dur - min)
        assertEquals(EndCredits(scene.startMs, false), pick(scene))
        assertEquals(EndCredits(scene.startMs, false), pick(null, scene))
        // Chapter-only marks without an end stay trusted however long they are.
        assertEquals(EndCredits(dur - 8 * min, true), pick(null, CreditsMark(dur - 8 * min, null)))
    }

    @Test fun postCreditsSceneNeedsMoreThanTwentySecondsAfter() {
        assertFalse(CreditsRules.hasPostCreditsScene(CreditsMark(0, null), dur))
        assertFalse(CreditsRules.hasPostCreditsScene(CreditsMark(0, dur - 20_000), dur))
        assertTrue(CreditsRules.hasPostCreditsScene(CreditsMark(0, dur - 20_001), dur))
    }

    private fun chapter(start: Long, end: Long?, name: String) = Chapter(start, end, name)

    private fun from(vararg chapters: Chapter) = CreditsRules.fromChapters(chapters.toList(), dur)

    @Test fun lastMatchingChapterWins() {
        assertEquals(
            CreditsMark(dur - 1 * min, dur),
            from(
                chapter(dur - 3 * min, dur - 1 * min, "Ending"),
                chapter(dur - 1 * min, dur, "Credits"),
            ),
        )
    }

    @Test fun missingChapterEndStaysOpen() {
        assertEquals(CreditsMark(dur - 2 * min, null), from(chapter(dur - 2 * min, null, "End credits")))
    }

    @Test fun chapterPlacementAndLengthLimits() {
        assertNull(from(chapter(dur - 10 * min - 1, dur - 8 * min, "Credits")))
        assertNull(from(chapter(dur - 6 * min, dur, "Credits").copy(startMs = dur - 6 * min, endMs = dur)))
        assertNull(from(chapter(dur - 8 * min, dur - 3 * min - 1, "Credits")))
        assertEquals(
            CreditsMark(dur - 8 * min, dur - 3 * min),
            from(chapter(dur - 8 * min, dur - 3 * min, "Credits")),
        )
        // First half of a short file.
        assertNull(CreditsRules.fromChapters(listOf(chapter(1 * min, 2 * min, "Credits")), 4 * min))
    }

    @Test fun weakNameOnlyForTheLastChapter() {
        assertEquals(CreditsMark(dur - 2 * min, dur), from(chapter(dur - 2 * min, dur, "Finale")))
        assertNull(from(chapter(dur - 4 * min, dur - 2 * min, "Finale"), chapter(dur - 2 * min, dur, "Chapter 9")))
        assertNull(from())
    }

    private fun three(server: CreditsMark?, online: CreditsMark?, chapter: CreditsMark? = null) =
        CreditsRules.pick(listOfNotNull(server), listOfNotNull(online), chapter, dur)

    @Test fun serverMarkBeatsALaterDatabaseMark() {
        val server = CreditsMark(dur - 3 * min, dur)
        val later = CreditsMark(dur - 2 * min, null)
        assertEquals(EndCredits(server.startMs, true), three(server, later, CreditsMark(dur - 1 * min, null)))
    }

    @Test fun implausibleServerMarkFallsBack() {
        val wrong = CreditsMark(1_000, 60_000)
        val db = CreditsMark(dur - 2 * min, null)
        val chapter = CreditsMark(dur - 3 * min, null)
        assertEquals(EndCredits(db.startMs, true), three(wrong, db, chapter))
        assertEquals(EndCredits(chapter.startMs, true), three(wrong, null, chapter))
        assertNull(three(wrong, null))
    }

    @Test fun serverMarkEndingEarlyForbidsTheEarlySwitch() {
        val server = CreditsMark(dur - 3 * min, dur - 20_001)
        assertEquals(EndCredits(server.startMs, false), three(server, CreditsMark(dur - 3 * min, dur)))
    }
}
