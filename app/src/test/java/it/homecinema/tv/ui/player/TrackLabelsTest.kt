package it.homecinema.tv.ui.player

import androidx.media3.common.MimeTypes
import it.homecinema.tv.user.model.TrackSpec
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Locale

class TrackLabelsTest {
    private val s = LabelStrings(
        unknownLanguage = "Unknown language",
        forced = { "$it (forced)" },
        track = { "Track $it" },
        mono = "Mono",
        stereo = "Stereo",
    )

    private lateinit var previousLocale: Locale

    // Language names follow the default locale: pin it so the expectations are deterministic.
    @Before fun pinLocale() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
    }

    @After fun restoreLocale() = Locale.setDefault(previousLocale)

    @Test fun languageNamesInDefaultLocale() {
        assertEquals("Italian", TrackLabels.languageName("ita"))
        assertEquals("Italian", TrackLabels.languageName("it"))
        assertEquals("English", TrackLabels.languageName("eng"))
        assertEquals("German", TrackLabels.languageName("ger"))
        assertEquals("French", TrackLabels.languageName("fra"))
        assertEquals("English (United States)", TrackLabels.languageName("en-US"))
    }

    @Test fun languageNamesFollowTheDeviceLanguage() {
        Locale.setDefault(Locale.ITALY)
        assertEquals("Italiano", TrackLabels.languageName("ita"))
        assertEquals("Inglese", TrackLabels.languageName("eng"))
    }

    @Test fun unknownLanguages() {
        assertNull(TrackLabels.languageName(null))
        assertNull(TrackLabels.languageName(""))
        assertNull(TrackLabels.languageName("und"))
        assertNull(TrackLabels.languageName("qaa"))
        assertEquals("Unknown language", TrackLabels.audio(TrackSpec(language = "und"), false, s))
        assertEquals("Unknown language", TrackLabels.text(TrackSpec(language = null), s))
    }

    @Test fun labelWithoutLanguage() {
        assertEquals("Director's commentary", TrackLabels.audio(TrackSpec(language = null, label = "Director's commentary"), false, s))
        assertEquals("Director's commentary", TrackLabels.text(TrackSpec(language = "und", label = " Director's commentary "), s))
        // With a known language, the language wins.
        assertEquals("Italian", TrackLabels.audio(TrackSpec("it", "ITA DTS-HD MA"), false, s))
    }

    @Test fun formatsAndChannels() {
        assertEquals("Italian · DTS 5.1", TrackLabels.audio(TrackSpec("ita", null, 6, MimeTypes.AUDIO_DTS), true, s))
        assertEquals("Italian", TrackLabels.audio(TrackSpec("ita", null, 6, MimeTypes.AUDIO_DTS), false, s))
        assertEquals("Dolby Digital", TrackLabels.codecName(MimeTypes.AUDIO_AC3))
        assertEquals("Dolby Digital Plus", TrackLabels.codecName(MimeTypes.AUDIO_E_AC3))
        assertEquals("Dolby Digital Plus", TrackLabels.codecName(MimeTypes.AUDIO_E_AC3_JOC))
        assertEquals("Dolby TrueHD", TrackLabels.codecName(MimeTypes.AUDIO_TRUEHD))
        assertEquals("DTS-HD", TrackLabels.codecName(MimeTypes.AUDIO_DTS_HD))
        assertEquals("AAC", TrackLabels.codecName(MimeTypes.AUDIO_AAC))
        assertNull(TrackLabels.codecName("audio/x-unknown"))
        assertEquals("Mono", TrackLabels.channelsName(1, s))
        assertEquals("Stereo", TrackLabels.channelsName(2, s))
        assertEquals("7.1", TrackLabels.channelsName(8, s))
        assertNull(TrackLabels.channelsName(null, s))
        assertEquals("English · Dolby TrueHD 7.1", TrackLabels.audio(TrackSpec("en", null, 8, MimeTypes.AUDIO_TRUEHD), true, s))
    }

    @Test fun twoItalianTracksDifferByFormatOrChannels() {
        val labels = TrackLabels.audioLabels(
            listOf(
                TrackSpec("it", null, 6, MimeTypes.AUDIO_DTS),
                TrackSpec("it", null, 6, MimeTypes.AUDIO_AC3),
                TrackSpec("it", null, 2, MimeTypes.AUDIO_AC3),
                TrackSpec("en", null, 6, MimeTypes.AUDIO_DTS),
            ),
            s,
        )
        assertEquals(listOf("Italian · DTS 5.1", "Italian · Dolby Digital 5.1", "Italian · Dolby Digital Stereo", "English"), labels)
    }

    @Test fun identicalItemsAreDistinguished() {
        // Same format: first the track label, then the number.
        val byLabel = TrackLabels.audioLabels(
            listOf(TrackSpec("it", "Movie", 6, MimeTypes.AUDIO_AC3), TrackSpec("it", "Commentary", 6, MimeTypes.AUDIO_AC3)),
            s,
        )
        assertEquals(listOf("Italian · Dolby Digital 5.1 · Movie", "Italian · Dolby Digital 5.1 · Commentary"), byLabel)
        val byNumber = TrackLabels.textLabels(listOf(TrackSpec("it"), TrackSpec("it")), s)
        assertEquals(listOf("Italian · Track 1", "Italian · Track 2"), byNumber)
    }

    @Test fun forcedSubtitles() {
        assertEquals("Italian (forced)", TrackLabels.text(TrackSpec("ita", forced = true), s))
        assertEquals(
            listOf("Italian", "Italian (forced)", "English"),
            TrackLabels.textLabels(listOf(TrackSpec("it"), TrackSpec("it", forced = true), TrackSpec("eng")), s),
        )
    }
}
