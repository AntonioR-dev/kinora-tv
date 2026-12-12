package it.homecinema.tv.ui.settings

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLanguagesTest {
    private val release = AppLanguages.available(debug = false)
    private val debug = AppLanguages.available(debug = true)

    @Test fun nullBlankAndSystemFollowTheSystem() {
        assertNull(AppLanguages.resolve(null, release))
        assertNull(AppLanguages.resolve("", release))
        assertNull(AppLanguages.resolve(AppLanguages.SYSTEM, release))
    }

    @Test fun unknownValueFollowsTheSystem() {
        assertNull(AppLanguages.resolve("xx", release))
    }

    @Test fun knownTagsResolve() {
        assertEquals(Locale.forLanguageTag("it"), AppLanguages.resolve("it", release))
        assertEquals(Locale.forLanguageTag("en"), AppLanguages.resolve("en", release))
    }

    @Test fun pseudoLocalesOnlyInDebug() {
        assertNull(AppLanguages.resolve("en-XA", release))
        assertEquals(Locale.forLanguageTag("ar-XB"), AppLanguages.resolve("ar-XB", debug))
    }

    @Test fun effectiveLocaleIsTheSavedOneOrTheClosestAvailableToTheSystem() {
        assertEquals(Locale.forLanguageTag("it"), AppLanguages.effectiveLocale("it", Locale.JAPANESE, release))
        assertEquals(Locale.forLanguageTag("en"), AppLanguages.effectiveLocale("en", Locale.ITALIAN, release))
        assertEquals(Locale.forLanguageTag("it"), AppLanguages.effectiveLocale(AppLanguages.SYSTEM, Locale.ITALY, release))
        // device in a language the app has no translation for: English, never the device language
        assertEquals(Locale.forLanguageTag("en"), AppLanguages.effectiveLocale(AppLanguages.SYSTEM, Locale.JAPANESE, release))
        assertEquals(Locale.forLanguageTag("en"), AppLanguages.effectiveLocale(null, Locale.forLanguageTag("pt-BR"), release))
        // device in a supported language: that language
        assertEquals(Locale.forLanguageTag("de"), AppLanguages.effectiveLocale(AppLanguages.SYSTEM, Locale.GERMANY, release))
        assertEquals(Locale.forLanguageTag("es"), AppLanguages.effectiveLocale(null, Locale.forLanguageTag("es-ES"), release))
        assertEquals(Locale.forLanguageTag("fr"), AppLanguages.effectiveLocale(null, Locale.FRANCE, release))
    }

    @Test fun reopenSettingsFlagIsConsumedOnce() {
        LanguagePrefs.consumeReopenSettings()
        assertFalse(LanguagePrefs.consumeReopenSettings())
        LanguagePrefs.requestReopenSettings()
        assertTrue(LanguagePrefs.consumeReopenSettings())
        assertFalse(LanguagePrefs.consumeReopenSettings())
    }

    @Test fun tagsAreUniqueAndNeverSystem() {
        for (list in listOf(release, debug)) {
            val tags = list.map { it.tag }
            assertEquals(tags.size, tags.toSet().size)
            assertTrue(AppLanguages.SYSTEM !in tags)
        }
    }
}
