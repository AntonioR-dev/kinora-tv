package it.homecinema.tv.library.tmdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PosterPickerTest {
    private fun p(
        path: String,
        lang: String? = null,
        vote: Double = 5.0,
        count: Int = 1,
        width: Int = 1000,
        ratio: Double = 0.667,
    ) = PosterCandidate(path, lang, vote, count, width, ratio)

    @Test fun emptyGivesNull() {
        assertNull(PosterPicker.pick(emptyList()))
    }

    @Test fun languageNullBlankOrXxAcceptedOthersNot() {
        assertEquals("/n.jpg", PosterPicker.pick(listOf(p("/n.jpg", null))))
        assertEquals("/v.jpg", PosterPicker.pick(listOf(p("/v.jpg", ""))))
        assertEquals("/x.jpg", PosterPicker.pick(listOf(p("/x.jpg", "xx"))))
        assertEquals("/X.jpg", PosterPicker.pick(listOf(p("/X.jpg", " XX "))))
        assertNull(PosterPicker.pick(listOf(p("/en.jpg", "en", vote = 9.0), p("/it.jpg", "it", vote = 9.0))))
    }

    @Test fun aspectRatioOutOfRangeDiscarded() {
        assertNull(PosterPicker.pick(listOf(p("/a.jpg", ratio = 0.59), p("/b.jpg", ratio = 0.76))))
        assertEquals("/lo.jpg", PosterPicker.pick(listOf(p("/lo.jpg", ratio = 0.6))))
        assertEquals("/hi.jpg", PosterPicker.pick(listOf(p("/hi.jpg", ratio = 0.75))))
    }

    @Test fun widthBelow500Discarded() {
        assertNull(PosterPicker.pick(listOf(p("/s.jpg", width = 499))))
        assertEquals("/ok.jpg", PosterPicker.pick(listOf(p("/ok.jpg", width = 500))))
    }

    @Test fun emptyPathDiscarded() {
        assertNull(PosterPicker.pick(listOf(p("  ", vote = 9.0))))
        assertEquals("/ok.jpg", PosterPicker.pick(listOf(p("", vote = 9.0), p("/ok.jpg", vote = 1.0))))
    }

    @Test fun orderedByVoteThenCountThenWidth() {
        assertEquals("/best.jpg", PosterPicker.pick(listOf(p("/a.jpg", vote = 4.0, count = 99), p("/best.jpg", vote = 6.0))))
        assertEquals("/many.jpg", PosterPicker.pick(listOf(p("/few.jpg", count = 2), p("/many.jpg", count = 10))))
        assertEquals("/wide.jpg", PosterPicker.pick(listOf(p("/narrow.jpg", width = 600), p("/wide.jpg", width = 2000))))
    }

    @Test fun pathIsTrimmed() {
        assertEquals("/t.jpg", PosterPicker.pick(listOf(p(" /t.jpg "))))
    }
}
