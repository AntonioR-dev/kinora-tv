package it.homecinema.tv.ui.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import it.homecinema.tv.ui.settings.SubMode
import it.homecinema.tv.ui.settings.TrackSettings
import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.TrackSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** End of file, subtitles following the audio and menu picks. Formats carry no language on the JVM (see TrackMenusTest). */
class TrackFollowTest {
    private val base: TrackSelectionParameters = TrackSelectionParameters.DEFAULT
    private val group = trackGroup(
        C.TRACK_TYPE_TEXT,
        Format.Builder().setId("s1").setLabel("Full").setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).build(),
    )
    private val tracks = Tracks(listOf(Tracks.Group(group, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false))))

    private fun preference(mode: SubMode) = TrackPreference(TrackSettings(subMode = mode), "it")

    @Test fun onlyWithoutASubtitleChoice() {
        assertTrue(followsAudio(null))
        assertTrue(followsAudio(TrackChoice(audio = TrackSpec("en"), textDelayMs = 100)))
        assertFalse(followsAudio(TrackChoice(text = TrackSpec("it"))))
        assertFalse(followsAudio(TrackChoice(textOff = true)))
    }

    @Test fun asInFileIsNotReworked() {
        assertNull(subtitlesForAudio(base, base, tracks, "en", preference(SubMode.FILE)))
    }

    @Test fun forcedOnlyThenBackToTheFileForUntaggedAudio() {
        val forced = subtitlesForAudio(base, base, tracks, "en", preference(SubMode.FORCED))!!
        assertTrue(textOffChecked(forced))
        val back = subtitlesForAudio(forced, base, tracks, null, preference(SubMode.AUTO))!!
        assertFalse(textOffChecked(back))
        assertEquals(base.ignoredTextSelectionFlags, back.ignoredTextSelectionFlags)
    }

    @Test fun pickingNoneWhileForcedOnlyIsRemembered() {
        val params = preferenceParams(base, TrackSettings(subMode = SubMode.FORCED), null)
        // The pick changes no parameter: only the menu activation tells.
        assertTrue(changedTrackTypes(params, textOffParams(params)).isEmpty())
        val choice = pickedChoice(null, C.TRACK_TYPE_TEXT, textOffParams(params))
        assertEquals(TrackChoice(textOff = true), choice)
    }

    @Test fun endOfFile() {
        fun end(
            hasNext: Boolean = true,
            autoplay: Boolean = true,
            dismissed: Boolean = false,
            panel: Boolean = false,
            delay: Boolean = false,
            error: Boolean = false,
        ) = EndAction.of(hasNext, autoplay, dismissed, panel, delay, error)

        assertEquals(EndAction.PLAY_NEXT, end())
        assertEquals(EndAction.OFFER_NEXT, end(autoplay = false))
        assertEquals(EndAction.OFFER_NEXT, end(autoplay = false, delay = true))
        assertEquals(EndAction.SHOW_CONTROLS, end(delay = true))
        listOf(end(hasNext = false), end(autoplay = false, dismissed = true), end(panel = true), end(error = true))
            .forEach { assertEquals(EndAction.SHOW_CONTROLS, it) }
    }
}
