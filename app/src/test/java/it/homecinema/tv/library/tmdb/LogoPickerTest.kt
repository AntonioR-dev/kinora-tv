package it.homecinema.tv.library.tmdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogoPickerTest {
    private fun logo(
        path: String,
        lang: String?,
        vote: Double = 0.0,
        count: Int = 0,
        width: Int = 500,
        ratio: Double = 2.5,
    ) = LogoCandidate(path, lang, vote, count, width, ratio)

    @Test
    fun emptyListGivesNull() {
        assertNull(LogoPicker.pick(emptyList()))
    }

    @Test
    fun svgDiscardedEvenIfBetterAndEvenItalian() {
        val r = LogoPicker.pick(listOf(logo("/a.svg", "it", vote = 9.0), logo("/b.png", "it", vote = 1.0)))
        assertEquals("/b.png", r)
        assertNull(LogoPicker.pick(listOf(logo("/a.svg", "it"), logo("/c.SVG", "en"))))
    }

    @Test
    fun pngExtensionIsCaseInsensitive() {
        assertEquals("/a.PNG", LogoPicker.pick(listOf(logo("/a.PNG", "it"))))
    }

    @Test
    fun italianBeforeEnglishBeforeNoLanguage() {
        val none = logo("/none.png", null, vote = 10.0, count = 99)
        val en = logo("/en.png", "en", vote = 5.0)
        val it = logo("/it.png", "it", vote = 1.0)
        assertEquals("/it.png", LogoPicker.pick(listOf(none, en, it)))
        assertEquals("/en.png", LogoPicker.pick(listOf(none, en)))
        assertEquals("/none.png", LogoPicker.pick(listOf(none)))
    }

    @Test
    fun blankLanguageCountsAsNoLanguage() {
        assertEquals("/blank.png", LogoPicker.pick(listOf(logo("/blank.png", ""), logo("/fr.png", "fr"))))
    }

    @Test
    fun otherLanguagesExcluded() {
        assertNull(LogoPicker.pick(listOf(logo("/fr.png", "fr", vote = 10.0), logo("/de.png", "de"))))
        assertEquals("/en.png", LogoPicker.pick(listOf(logo("/fr.png", "fr", vote = 10.0), logo("/en.png", "en"))))
    }

    @Test
    fun xxLogosExcludedEvenWithHighestVote() {
        // With include_image_language=...,xx they arrive too: they must not overtake it > en > no language.
        val xx = logo("/xx.png", "xx", vote = 10.0, count = 99, width = 4000)
        assertEquals("/it.png", LogoPicker.pick(listOf(xx, logo("/it.png", "it"))))
        assertEquals("/en.png", LogoPicker.pick(listOf(xx, logo("/en.png", "en"))))
        assertEquals("/none.png", LogoPicker.pick(listOf(xx, logo("/none.png", null))))
        assertNull(LogoPicker.pick(listOf(xx)))
    }

    @Test
    fun sameLanguageHighestVoteWins() {
        val r = LogoPicker.pick(listOf(logo("/low.png", "it", vote = 2.0), logo("/high.png", "it", vote = 5.3)))
        assertEquals("/high.png", r)
    }

    @Test
    fun sameVoteVoteCountWinsThenWidth() {
        val few = logo("/few.png", "en", vote = 5.0, count = 1, width = 4000)
        val many = logo("/many.png", "en", vote = 5.0, count = 7, width = 300)
        assertEquals("/many.png", LogoPicker.pick(listOf(few, many)))
        val narrow = logo("/narrow.png", "en", vote = 5.0, count = 7, width = 300)
        val wide = logo("/wide.png", "en", vote = 5.0, count = 7, width = 1200)
        assertEquals("/wide.png", LogoPicker.pick(listOf(narrow, wide)))
    }

    @Test
    fun nearlySquareLogoAllowed() {
        assertEquals("/square.png", LogoPicker.pick(listOf(logo("/square.png", "it", ratio = 0.988))))
        assertEquals("/limit.png", LogoPicker.pick(listOf(logo("/limit.png", "it", ratio = 0.9))))
    }

    @Test
    fun tooTallLogoDiscarded() {
        assertNull(LogoPicker.pick(listOf(logo("/vertical.png", "it", vote = 9.0, ratio = 0.8))))
        assertNull(LogoPicker.pick(listOf(logo("/almost.png", "it", ratio = 0.89))))
        val vertical = logo("/vertical.png", "it", vote = 9.0, ratio = 0.8)
        val wide = logo("/wide.png", "en", ratio = 2.0)
        assertEquals("/wide.png", LogoPicker.pick(listOf(vertical, wide)))
    }

    @Test
    fun wideEnglishLogoBeforeSquareItalian() {
        val squareIt = logo("/square-it.png", "it", vote = 9.0, ratio = 0.988)
        val wideEn = logo("/wide-en.png", "en", vote = 1.0, ratio = 2.5)
        assertEquals("/wide-en.png", LogoPicker.pick(listOf(squareIt, wideEn)))
        // A logo with aspect ratio 1.0 already counts as "wide".
        assertEquals("/one-en.png", LogoPicker.pick(listOf(squareIt, logo("/one-en.png", "en", ratio = 1.0))))
    }

    @Test
    fun twoSquaresLanguageOrderApplies() {
        val en = logo("/en.png", "en", vote = 9.0, ratio = 0.95)
        val it = logo("/it.png", "it", vote = 1.0, ratio = 0.988)
        assertEquals("/it.png", LogoPicker.pick(listOf(en, it)))
    }

    @Test
    fun wideLogosKeepTheUsualOrder() {
        val itLow = logo("/it.png", "it", vote = 1.0, ratio = 1.0)
        val enHigh = logo("/en.png", "en", vote = 9.0, ratio = 3.0)
        assertEquals("/it.png", LogoPicker.pick(listOf(enHigh, itLow)))
        val a = logo("/a.png", "it", vote = 2.0, ratio = 2.0)
        val b = logo("/b.png", "it", vote = 5.0, ratio = 3.0)
        assertEquals("/b.png", LogoPicker.pick(listOf(a, b)))
    }
}
