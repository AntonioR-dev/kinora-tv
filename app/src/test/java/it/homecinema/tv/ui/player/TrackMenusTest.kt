package it.homecinema.tv.ui.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Track menu parameters read by the saving functions (TrackMemory). On the JVM the TrackGroup
 * constructor calls android.text.TextUtils (not available): the group is created without its constructor
 * and its fields are set directly (see [trackGroup]). For the same reason the Formats have no language (normalization uses
 * TextUtils); the per-language labels are tested in TrackLabelsTest, on TrackSpec.
 */
class TrackMenusTest {
    private val itaDts = Format.Builder().setId("a1").setLabel("ITA DTS").setSampleMimeType(MimeTypes.AUDIO_DTS).setChannelCount(6).build()
    private val itaAc3 = Format.Builder().setId("a2").setLabel("ITA AC3").setSampleMimeType(MimeTypes.AUDIO_AC3).setChannelCount(6).build()
    private val truehd = Format.Builder().setId("a3").setSampleMimeType(MimeTypes.AUDIO_TRUEHD).setChannelCount(8).build()
    private val subFull = Format.Builder().setId("s1").setLabel("Full").setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).build()
    private val subForced = Format.Builder().setId("s2").setLabel("Forced").setSampleMimeType(MimeTypes.APPLICATION_SUBRIP)
        .setSelectionFlags(C.SELECTION_FLAG_FORCED).build()

    private val audioGroup = trackGroup(C.TRACK_TYPE_AUDIO, itaDts, itaAc3)
    private val truehdGroup = trackGroup(C.TRACK_TYPE_AUDIO, truehd)
    private val textGroup1 = trackGroup(C.TRACK_TYPE_TEXT, subFull)
    private val textGroup2 = trackGroup(C.TRACK_TYPE_TEXT, subForced)

    private val tracks = Tracks(
        listOf(
            // The second audio track is in use; TrueHD is not supported (it is hidden).
            Tracks.Group(audioGroup, false, intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED), booleanArrayOf(false, true)),
            Tracks.Group(truehdGroup, false, intArrayOf(C.FORMAT_UNSUPPORTED_SUBTYPE), booleanArrayOf(false)),
            Tracks.Group(textGroup1, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
            Tracks.Group(textGroup2, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
        ),
    )

    private val base: TrackSelectionParameters = TrackSelectionParameters.DEFAULT

    @Test fun onlySupportedOptionsWithSelection() {
        val audio = audioOptions(tracks)
        assertEquals(listOf("ITA DTS", "ITA AC3"), audio.map { it.spec.label })
        assertEquals(listOf(false, true), audio.map { it.selected })
        assertEquals(1, audioCheckedIndex(audio))
        val text = textOptions(tracks)
        assertEquals(listOf("Full", "Forced"), text.map { it.spec.label })
        assertTrue(text[1].spec.forced)
        assertEquals(6, audio[0].spec.channels)
        assertEquals(MimeTypes.AUDIO_DTS, audio[0].spec.mimeType)
    }

    @Test fun noneIsReadAsOff() {
        val params = textOffParams(base)
        assertEquals(null to true, chosenText(params))
        assertTrue(textOffChecked(params))
        assertEquals(setOf(C.TRACK_TYPE_TEXT), changedTrackTypes(base, params))
        // The check mark goes on "None" even if a forced track is in use.
        assertEquals(0, textCheckedIndex(textOptions(tracks), params))
    }

    @Test fun noneRemovingAPinnedTrack() {
        val chosen = textParams(base, textOptions(tracks)[0].override)
        val off = textOffParams(chosen)
        assertEquals(null to true, chosenText(off))
        assertEquals(setOf(C.TRACK_TYPE_TEXT), changedTrackTypes(chosen, off))
    }

    @Test fun chosenSubtitleReadBack() {
        val option = textOptions(tracks)[0]
        val params = textParams(base, option.override)
        assertEquals(option.spec to false, chosenText(params))
        assertFalse(textOffChecked(params))
        assertEquals(setOf(C.TRACK_TYPE_TEXT), changedTrackTypes(base, params))
    }

    @Test fun subtitleAfterNoneReadBack() {
        // After "None" the ignored flags remain: the pinned track still counts.
        val option = textOptions(tracks)[1]
        val params = textParams(textOffParams(base), option.override)
        assertEquals(option.spec to false, chosenText(params))
        assertFalse(textOffChecked(params))
    }

    @Test fun chosenAudioReadBack() {
        val option = audioOptions(tracks)[0]
        val params = audioParams(base, option.override)
        assertEquals(option.spec, chosenAudio(params))
        assertEquals(setOf(C.TRACK_TYPE_AUDIO), changedTrackTypes(base, params))
        // Audio does not touch the subtitle choice, even after "None".
        val off = textOffParams(base)
        assertEquals(setOf(C.TRACK_TYPE_AUDIO), changedTrackTypes(off, audioParams(off, option.override)))
        assertEquals(null to true, chosenText(audioParams(off, option.override)))
    }

    @Test fun audioReEnablesTheType() {
        val disabled = base.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        val params = audioParams(disabled, audioOptions(tracks)[1].override)
        assertFalse(C.TRACK_TYPE_AUDIO in params.disabledTrackTypes)
        assertEquals(audioOptions(tracks)[1].spec, chosenAudio(params))
    }

    @Test fun noChoiceNothingOff() {
        assertEquals(null to false, chosenText(base))
        assertNull(chosenAudio(base))
        assertFalse(textOffChecked(base))
        // Without "None" the check mark goes to the track in use (the forced one, item 2 after "None").
        assertEquals(2, textCheckedIndex(textOptions(tracks), base))
        // No track in use: the check mark goes on "None".
        val none = textOptions(tracks).map { it.copy(selected = false) }
        assertEquals(0, textCheckedIndex(none, base))
    }

    @Test fun withoutAudioEmptyMenu() {
        val only = Tracks(listOf(Tracks.Group(truehdGroup, false, intArrayOf(C.FORMAT_UNSUPPORTED_TYPE), booleanArrayOf(false))))
        assertTrue(audioOptions(only).isEmpty())
        assertEquals(-1, audioCheckedIndex(audioOptions(only)))
    }
}
