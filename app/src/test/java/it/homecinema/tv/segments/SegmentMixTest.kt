package it.homecinema.tv.segments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SegmentMixTest {
    private val duration = 2_700_000L

    private fun intro(s: Long, e: Long) = SkipRange(SkipKind.INTRO, s, e)
    private fun recap(s: Long, e: Long) = SkipRange(SkipKind.RECAP, s, e)

    private val chapterRanges = listOf(intro(100_000, 160_000))
    private val chapterCredits = CreditsMark(duration - 100_000, null)
    private val server = Segments(
        listOf(intro(110_000, 170_000), recap(0, 40_000)),
        listOf(CreditsMark(duration - 150_000, duration)),
    )
    private val online = Segments(
        listOf(intro(120_000, 180_000), recap(10_000, 50_000)),
        listOf(CreditsMark(duration - 120_000, null)),
    )

    @Test fun anyArrivalOrderGivesTheSameResult() {
        val answers = listOf<(SegmentMix) -> Unit>(
            {
                it.chapterRanges = chapterRanges
                it.chapterCredits = chapterCredits
            },
            { it.server = server },
            { it.online = online },
        )
        val expected = MixedSegments(
            listOf(recap(0, 40_000), intro(100_000, 160_000)),
            EndCredits(duration - 150_000, true),
            SegmentSource.SERVER,
            SegmentSource.CHAPTER,
            SegmentSource.SERVER,
        )
        for (order in listOf("012", "021", "102", "120", "201", "210")) {
            val mix = SegmentMix()
            for (i in order) {
                answers[i.digitToInt()](mix)
                mix.result(duration, true)
            }
            assertEquals(order, expected, mix.result(duration, true))
        }
    }

    @Test fun withoutServerSegmentsNothingChanges() {
        val mix = SegmentMix()
        mix.chapterRanges = chapterRanges
        mix.chapterCredits = chapterCredits
        mix.online = online
        val result = mix.result(duration, true)
        assertEquals(SkipRanges.merge(chapterRanges, emptyList(), online.skips, duration), result.ranges)
        assertEquals(CreditsRules.pick(online.credits, chapterCredits, duration), result.credits)
        assertEquals(SegmentSource.DB, result.creditsSource)
        assertEquals(SegmentSource.DB, result.recapSource)
    }

    @Test fun chapterCreditsAreNamed() {
        val mix = SegmentMix()
        mix.chapterCredits = chapterCredits
        assertEquals(SegmentSource.CHAPTER, mix.result(duration, true).creditsSource)
    }

    @Test fun aTrimmedRecapKeepsItsSourceAndADroppedOneHasNone() {
        val mix = SegmentMix()
        mix.chapterRanges = listOf(intro(60_000, 150_000))
        mix.server = Segments(listOf(recap(0, 90_000)))
        val trimmed = mix.result(duration, true)
        assertEquals(recap(0, 60_000), trimmed.ranges.first())
        assertEquals(SegmentSource.SERVER, trimmed.recapSource)
        mix.server = Segments(listOf(recap(55_000, 100_000)))
        assertEquals(SegmentSource.NONE, mix.result(duration, true).recapSource)
    }

    @Test fun whereIntrosAreNotSkippedTheCreditsStay() {
        val mix = SegmentMix()
        mix.server = server
        val result = mix.result(duration, false)
        assertEquals(emptyList<SkipRange>(), result.ranges)
        assertEquals(EndCredits(duration - 150_000, true), result.credits)
        assertEquals(SegmentSource.NONE, result.introSource)
        assertEquals(SegmentSource.NONE, result.recapSource)
    }

    @Test fun aNewInstanceIsEmpty() {
        val result = SegmentMix().result(duration, true)
        assertEquals(emptyList<SkipRange>(), result.ranges)
        assertNull(result.credits)
        assertEquals(SegmentSource.NONE, result.creditsSource)
    }
}
