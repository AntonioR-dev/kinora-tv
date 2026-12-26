package it.homecinema.tv.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreditsTest {
    /** The repository file behind an asset, as in the BundleLicenses task of app/build.gradle.kts. */
    private fun source(asset: String) = File(
        "..",
        when (asset) {
            "GPL-3.0.txt" -> "LICENSE"
            NOTICE_FILE -> "NOTICE"
            else -> "docs/licenses/$asset"
        },
    )

    @Test fun everyTextExists() {
        (License.entries.map { it.file } + CREDITS.mapNotNull { it.file }).forEach {
            assertTrue(it, source(it).length() > 0)
        }
    }

    @Test fun idsAreUnique() = assertEquals(CREDITS.size, CREDITS.map { it.id }.toSet().size)

    @Test fun paragraphsJoinWrappedLines() {
        val text = "One\n  two\n \nThree\r\n\n\n- four\n- five\n"
        assertEquals(listOf("One two", "Three", "- four - five"), paragraphs(text, reflow = true))
        assertEquals(listOf("One\n  two", "Three", "- four\n- five"), paragraphs(text, reflow = false))
    }
}
