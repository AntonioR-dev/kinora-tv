package it.homecinema.tv.profile

import it.homecinema.tv.ui.settings.AppLanguages
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The languages compared to decide whether a switch recreates the activity (see [ProfileGraph]). */
class SwitchLanguageTest {
    private fun shown(saved: String, device: String, debug: Boolean = false) =
        AppLanguages.effectiveLocale(saved, Locale.forLanguageTag(device), AppLanguages.available(debug)).toLanguageTag()

    @Test fun `system and the device's own language are the same`() {
        assertEquals(shown("system", "en-US"), shown("en", "en-US"))
        assertEquals(shown("system", "it-IT"), shown("it", "it-IT"))
    }

    @Test fun `a device language without translation shows English`() {
        assertEquals(shown("system", "pt-BR"), shown("en", "pt-BR"))
    }

    @Test fun `different interface languages differ`() {
        assertNotEquals(shown("system", "en-US"), shown("it", "en-US"))
        assertNotEquals(shown("system", "it-IT"), shown("en", "it-IT"))
        assertNotEquals(shown("en-XA", "en-US", debug = true), shown("en", "en-US", debug = true))
    }
}
