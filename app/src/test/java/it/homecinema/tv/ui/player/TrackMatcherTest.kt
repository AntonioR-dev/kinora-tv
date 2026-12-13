package it.homecinema.tv.ui.player

import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.TrackSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackMatcherTest {
    private val itaDts = TrackSpec("it", "DTS 5.1", 6, "audio/vnd.dts")
    private val itaAc3 = TrackSpec("it", "AC3 5.1", 6, "audio/ac3")
    private val engDts = TrackSpec("en", "DTS-HD MA", 8, "audio/vnd.dts.hd")

    @Test fun sameLanguageAndLabel() {
        assertEquals(1, TrackMatcher.best(itaAc3, listOf(itaDts, itaAc3, engDts)))
        assertEquals(0, TrackMatcher.best(itaDts, listOf(itaDts, itaAc3, engDts)))
    }

    @Test fun differentLanguagesAreNotMixedUp() {
        assertNull(TrackMatcher.best(TrackSpec("fr"), listOf(itaDts, engDts)))
    }

    @Test fun otherEpisodeWithDifferentLabel() {
        // The next episode has Italian with another label: the language still counts.
        val other = TrackSpec("it", "Italian", 2, "audio/aac")
        assertEquals(1, TrackMatcher.best(itaDts, listOf(engDts, other)))
    }

    @Test fun forcedOrNotSubtitles() {
        val full = TrackSpec("it", null, null, "application/x-subrip")
        val forced = TrackSpec("it", "Forced", null, "application/x-subrip", forced = true)
        assertEquals(1, TrackMatcher.best(full.copy(), listOf(forced, full)))
        assertEquals(0, TrackMatcher.best(forced, listOf(forced, full)))
    }

    @Test fun caseAndUnd() {
        assertEquals(0, TrackMatcher.best(TrackSpec("IT"), listOf(TrackSpec("it"))))
        // "und" is equivalent to a missing language.
        assertEquals(0, TrackMatcher.best(TrackSpec(null, "Commentary"), listOf(TrackSpec("und", "Commentary"))))
    }

    // --- Update by type ---------------------------------------------------------

    @Test fun changingAudioDoesNotTouchSubtitles() {
        val saved = TrackChoice(audio = itaDts, text = TrackSpec("it"), textOff = false)
        assertEquals(saved.copy(audio = engDts), TrackChoices.withAudio(saved, engDts))
        val off = TrackChoice(textOff = true)
        assertEquals(TrackChoice(audio = itaAc3, textOff = true), TrackChoices.withAudio(off, itaAc3))
    }

    @Test fun changingSubtitlesDoesNotTouchAudio() {
        val saved = TrackChoice(audio = itaDts)
        assertEquals(TrackChoice(audio = itaDts, textOff = true), TrackChoices.withText(saved, null, off = true))
        val sub = TrackSpec("en")
        assertEquals(TrackChoice(audio = itaDts, text = sub), TrackChoices.withText(saved.copy(textOff = true), sub, off = false))
        // With no previous choice it starts from the empty one.
        assertEquals(TrackChoice(text = sub), TrackChoices.withText(null, sub, off = false))
    }

    @Test fun withDelaySetsOnlyTheDelay() {
        val sub = TrackSpec("it", null, null, "application/x-subrip")
        val saved = TrackChoice(audio = itaDts, text = sub)
        assertEquals(saved.copy(textDelayMs = 300), TrackChoices.withDelay(saved, 300))
        assertEquals(TrackChoice(textDelayMs = -1500), TrackChoices.withDelay(null, -1500))
        assertEquals(saved, TrackChoices.withDelay(saved.copy(textDelayMs = 300), 0))
    }

    @Test fun otherChoicesKeepTheDelay() {
        val sub = TrackSpec("it", null, null, "application/x-subrip")
        val saved = TrackChoice(audio = itaDts, text = sub, textDelayMs = 300)
        assertEquals(300, TrackChoices.withText(saved, null, off = true).textDelayMs)
        assertEquals(300, TrackChoices.withText(saved, sub, off = false).textDelayMs)
        assertEquals(300, TrackChoices.withAudio(saved, itaAc3).textDelayMs)
    }
}
