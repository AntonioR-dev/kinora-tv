package it.homecinema.tv.library.tmdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackdropPickerTest {
    private fun b(
        path: String,
        lang: String? = null,
        vote: Double = 5.0,
        count: Int = 1,
        width: Int = 1920,
        ratio: Double = 1.778,
    ) = BackdropCandidate(path, lang, vote, count, width, ratio)

    @Test fun emptyGivesNull() {
        assertNull(BackdropPicker.pick(null, emptyList()))
        assertNull(BackdropPicker.pick("/b.jpg", emptyList()))
    }

    @Test fun languageNullBlankOrXxAcceptedOthersNot() {
        assertEquals("/n.jpg", BackdropPicker.pick(null, listOf(b("/n.jpg", null))))
        assertEquals("/v.jpg", BackdropPicker.pick(null, listOf(b("/v.jpg", ""))))
        assertEquals("/s.jpg", BackdropPicker.pick(null, listOf(b("/s.jpg", "  "))))
        assertEquals("/x.jpg", BackdropPicker.pick(null, listOf(b("/x.jpg", "xx"))))
        assertEquals("/X.jpg", BackdropPicker.pick(null, listOf(b("/X.jpg", " XX "))))
        assertNull(BackdropPicker.pick(null, listOf(b("/en.jpg", "en"), b("/it.jpg", "it"))))
    }

    @Test fun aspectRatioOutOfRangeDiscarded() {
        assertNull(BackdropPicker.pick(null, listOf(b("/q.jpg", ratio = 1.59), b("/l.jpg", ratio = 1.91))))
        // bounds included
        assertEquals("/a.jpg", BackdropPicker.pick(null, listOf(b("/a.jpg", ratio = 1.6))))
        assertEquals("/z.jpg", BackdropPicker.pick(null, listOf(b("/z.jpg", ratio = 1.9))))
    }

    @Test fun widthBelow1280Discarded() {
        assertNull(BackdropPicker.pick(null, listOf(b("/p.jpg", width = 1279))))
        assertEquals("/ok.jpg", BackdropPicker.pick(null, listOf(b("/ok.jpg", width = 1280))))
    }

    @Test fun emptyPathDiscarded() {
        assertNull(BackdropPicker.pick(null, listOf(b("  ", vote = 9.0))))
    }

    @Test fun primaryWinsIfEligible() {
        val list = listOf(b("/high.jpg", vote = 9.0, count = 50), b("/primary.jpg", vote = 2.0, count = 1, width = 1280))
        assertEquals("/primary.jpg", BackdropPicker.pick("/primary.jpg", list))
        assertEquals("/primary.jpg", BackdropPicker.pick(" /primary.jpg ", list))
    }

    @Test fun primaryNotEligibleOrMissingFallsBackToVote() {
        val list = listOf(b("/primary.jpg", "en", vote = 9.9), b("/a.jpg", vote = 4.0), b("/b.jpg", vote = 6.0))
        assertEquals("/b.jpg", BackdropPicker.pick("/primary.jpg", list))
        // primary not in the list
        assertEquals("/b.jpg", BackdropPicker.pick("/elsewhere.jpg", list.drop(1)))
        assertEquals("/b.jpg", BackdropPicker.pick(null, list.drop(1)))
    }

    @Test fun voteThenVoteCountThenWidth() {
        assertEquals(
            "/many.jpg",
            BackdropPicker.pick(null, listOf(b("/few.jpg", vote = 6.0, count = 2), b("/many.jpg", vote = 6.0, count = 9))),
        )
        assertEquals(
            "/wide.jpg",
            BackdropPicker.pick(
                null,
                listOf(b("/narrow.jpg", vote = 6.0, count = 9, width = 1920), b("/wide.jpg", vote = 6.0, count = 9, width = 3840)),
            ),
        )
        assertEquals(
            "/rated.jpg",
            BackdropPicker.pick(
                null,
                listOf(b("/wide.jpg", vote = 5.0, count = 99, width = 3840), b("/rated.jpg", vote = 5.5, count = 1, width = 1280)),
            ),
        )
    }

    @Test fun pathReturnedWithoutSpaces() {
        assertEquals("/t.jpg", BackdropPicker.pick(null, listOf(b(" /t.jpg "))))
    }
}
