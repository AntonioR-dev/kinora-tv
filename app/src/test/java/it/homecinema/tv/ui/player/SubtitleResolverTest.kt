package it.homecinema.tv.ui.player

import it.homecinema.tv.ui.player.SubtitlePick.ForcedOnly
import it.homecinema.tv.ui.player.SubtitlePick.Show
import it.homecinema.tv.ui.settings.SubMode
import it.homecinema.tv.user.model.TrackSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleResolverTest {
    private fun sub(language: String?, forced: Boolean = false, default: Boolean = false, sdh: Boolean = false, label: String? = null) =
        SubtitleTrack(language, forced, default, sdh, label)

    private val file = listOf(sub("ita", forced = true, default = true), sub("ita"), sub("eng"), sub("eng", forced = true))

    private fun pick(mode: SubMode, wanted: String, audio: String?, tracks: List<SubtitleTrack> = file) =
        SubtitleResolver.pick(mode, wanted, audio, tracks)

    @Test fun twoAndThreeLetterCodesAreOneLanguage() {
        val forms = mapOf(
            "it" to listOf("ita", "IT", "it-IT"),
            "en" to listOf("eng", "en-US", "en_GB"),
            "es" to listOf("spa", "es-419"),
            "de" to listOf("deu", "ger", "de-AT"),
            "fr" to listOf("fra", "fre"),
            "ja" to listOf("jpn"),
        )
        forms.forEach { (two, others) ->
            (others + two).forEach { assertEquals(it, two, LanguageCodes.normalize(it)) }
            others.filter { '-' !in it && '_' !in it }.forEach {
                assertEquals(it, 0, TrackMatcher.best(TrackSpec(two), listOf(TrackSpec(it))))
                assertEquals(it, Show(0), pick(SubMode.ALWAYS, two, null, listOf(sub(it))))
            }
        }
        listOf(null, "", "und", "zxx", "xx").forEach { assertNull(LanguageCodes.normalize(it)) }
    }

    @Test fun asInFileTouchesNothing() {
        assertEquals(SubtitlePick.FromFile, pick(SubMode.FILE, "it", "eng"))
    }

    @Test fun alwaysTakesTheFullTrackNotTheForcedOne() {
        assertEquals(Show(1), pick(SubMode.ALWAYS, "it", "ita"))
        assertEquals(Show(2), pick(SubMode.ALWAYS, "en", "ita"))
    }

    @Test fun autoShowsFullSubtitlesOnlyForAnotherAudioLanguage() {
        assertEquals(Show(1), pick(SubMode.AUTO, "it", "eng"))
        assertEquals(ForcedOnly, pick(SubMode.AUTO, "it", "ita"))
    }

    @Test fun autoLeavesUntaggedAudioToTheFile() {
        listOf(null, "und").forEach { assertEquals(SubtitlePick.FromFile, pick(SubMode.AUTO, "it", it)) }
    }

    @Test fun forcedPrefersTheAudioLanguageWithoutPinning() {
        assertEquals(ForcedOnly, pick(SubMode.FORCED, "it", "eng"))
        assertEquals(Show(0), pick(SubMode.FORCED, "it", "jpn"))
    }

    @Test fun aMissingLanguageShowsForcedOnly() {
        assertEquals(ForcedOnly, pick(SubMode.ALWAYS, "de", "eng"))
        assertEquals(ForcedOnly, pick(SubMode.ALWAYS, "de", "jpn"))
        assertEquals(ForcedOnly, pick(SubMode.AUTO, "de", "jpn"))
        assertEquals(ForcedOnly, pick(SubMode.FORCED, "de", "jpn", listOf(sub("de"), sub("ja", default = true))))
    }

    @Test fun forcedLabelsInEveryInterfaceLanguageRankLast() {
        listOf("Forced", "Forzati", "Forzados", "Forcés", "Erzwungen").forEach {
            assertEquals(it, Show(1), pick(SubMode.ALWAYS, "it", "eng", listOf(sub("it", label = it), sub("it"))))
        }
    }

    @Test fun fullTrackPreferences() {
        val tracks = listOf(sub("it", label = "Forzati"), sub("it", sdh = true), sub("it"), sub("it", default = true))
        assertEquals(Show(3), pick(SubMode.ALWAYS, "it", "eng", tracks))
        assertEquals(Show(0), pick(SubMode.ALWAYS, "it", "eng", tracks.take(1)))
    }
}
