package it.homecinema.tv.segments

import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterRangesTest {
    @Test fun namedChaptersBecomeRangesInOrder() {
        val chapters = listOf(
            Chapter(0, 30_000, "Recap"),
            Chapter(30_000, 120_000, "Intro"),
            Chapter(120_000, 900_000, "Chapter 01"),
        )
        assertEquals(
            listOf(SkipRange(SkipKind.RECAP, 0, 30_000), SkipRange(SkipKind.INTRO, 30_000, 120_000)),
            ChapterRanges.from(chapters, 1_000_000),
        )
    }

    @Test fun missingEndUsesDuration() =
        assertEquals(
            listOf(SkipRange(SkipKind.INTRO, 5_000, 1_000_000)),
            ChapterRanges.from(listOf(Chapter(5_000, null, "Opening")), 1_000_000),
        )

    @Test fun emptyOrReversedRangesDropped() {
        val chapters = listOf(Chapter(10_000, 10_000, "Intro"), Chapter(20_000, 10_000, "Recap"))
        assertEquals(emptyList<SkipRange>(), ChapterRanges.from(chapters, 1_000_000))
    }

    @Test fun nullNamesIgnored() = assertEquals(emptyList<SkipRange>(), ChapterRanges.from(listOf(Chapter(0, 5, null)), 100))
}
