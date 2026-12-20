package it.homecinema.tv.ui.settings

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackSettingsTest {
    @Test fun defaultsLeaveTheFileInCharge() {
        val s = TrackSettings.fromStored(null, null, null)
        assertEquals(TrackSettings(), s)
        assertEquals(SubMode.FILE, s.subMode)
        assertNull(s.audioLanguage("en"))
    }

    @Test fun unknownStoredValuesFallBack() {
        assertEquals(TrackSettings(), TrackSettings.fromStored("pt", "sometimes", "xx"))
        assertEquals(TrackSettings("original", SubMode.AUTO, "de"), TrackSettings.fromStored("original", "auto", "de"))
    }

    @Test fun modesCycleInOrder() {
        val seen = generateSequence(SubMode.FILE) { it.next() }.take(5).toList()
        assertEquals(listOf(SubMode.FILE, SubMode.AUTO, SubMode.ALWAYS, SubMode.FORCED, SubMode.FILE), seen)
    }

    @Test fun originalAudioUsesTheTitleLanguageWhenKnown() {
        val s = TrackSettings(audioLang = TrackSettings.ORIGINAL)
        assertEquals("ja", s.audioLanguage("ja"))
        assertEquals("zh", s.audioLanguage("cn"))
        assertNull(s.audioLanguage(null))
        assertNull(s.audioLanguage("xx"))
        assertEquals("fr", TrackSettings(audioLang = "fr").audioLanguage("en"))
    }

    @Test fun subtitleLanguageFollowsTheInterfaceUnlessChosen() {
        assertEquals("de", TrackSettings().subtitleLanguage("de"))
        assertEquals("es", TrackSettings().subtitleLanguage("es"))
        assertEquals("ja", TrackSettings(subLang = "ja").subtitleLanguage("de"))
    }

    @Test fun languageNamesAreWrittenInTheInterfaceLanguage() {
        val expected = mapOf(
            "it" to "italiano,inglese,spagnolo,tedesco,francese,giapponese",
            "en" to "Italian,English,Spanish,German,French,Japanese",
            "es" to "italiano,inglés,español,alemán,francés,japonés",
            "de" to "Italienisch,Englisch,Spanisch,Deutsch,Französisch,Japanisch",
            "fr" to "italien,anglais,espagnol,allemand,français,japonais",
        )
        expected.forEach { (ui, names) ->
            val locale = Locale.forLanguageTag(ui)
            assertEquals(ui, names, TrackSettings.LANGUAGES.joinToString(",") { LanguageNames.inSentence(it, locale) })
        }
        assertEquals("Italiano", LanguageNames.standalone("it", Locale.ITALIAN))
    }
}
