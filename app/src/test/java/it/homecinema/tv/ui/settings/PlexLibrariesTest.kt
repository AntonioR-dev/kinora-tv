package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.plex.PlexException
import it.homecinema.tv.data.plex.PlexGet
import it.homecinema.tv.data.plex.PlexResponse
import it.homecinema.tv.data.plex.assertNoSecret
import it.homecinema.tv.source.PlexSource
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Choosing the libraries of a saved source. All values are invented. */
class PlexLibrariesTest {
    private var error: Exception? = null
    private var body = listing("1" to "movie", "2" to "show", "3" to "artist", "4" to "movie", "1" to "movie")

    private fun listing(vararg sections: Pair<String, String>) =
        sections.joinToString(",", """{"MediaContainer":{"Directory":[""", "]}}") { (key, type) ->
            """{"key":"$key","type":"$type","title":"secret $key"}"""
        }

    private val server = PlexGet { _, _, _, _ ->
        error?.let { throw it }
        PlexResponse(200, body, null)
    }

    private fun editor(vararg chosen: String) =
        PlexLibraryEditor(server, PlexSource("machine-a", "account-a", "secret server", chosen.toSet()))

    private fun PlexLibraryEditor.choose() = step.value as PlexLibrariesStep.Choose

    @Test fun theSavedChoiceIsCheckedAmongTheVideoLibraries() = runBlocking {
        val editor = editor("1", "2")
        editor.load()

        assertEquals(listOf("1", "2", "4"), editor.choose().choice.rows.map { it.key })
        assertEquals(setOf("1", "2"), editor.choose().choice.checked)
        assertFalse(editor.choose().gone)
        assertNoSecret(editor.choose())
        assertNoSecret(editor.choose().choice)
    }

    @Test fun aLibraryThatIsGoneIsDroppedOnSaving() = runBlocking {
        val editor = editor("1", "9")
        editor.load()

        assertTrue(editor.choose().gone)
        val chosen = editor.chosen()!!
        assertEquals(setOf("1"), chosen.sections)
        assertEquals(listOf("secret 1"), chosen.sectionNames)
        assertEquals(PlexSource("machine-a", "account-a", "", emptySet()).id, chosen.id)
    }

    @Test fun nothingCheckedCannotBeSaved() = runBlocking {
        val editor = editor("9")
        editor.load()

        assertFalse(editor.choose().choice.canContinue)
        assertNull(editor.chosen())

        editor.toggle("4")
        assertEquals(setOf("4"), editor.chosen()!!.sections)
        editor.toggle("4")
        assertNull(editor.chosen())
    }

    @Test fun eachFailureHasItsStep() = runBlocking {
        val editor = editor("1")
        val expected = mapOf(
            PlexException(PlexException.Kind.NETWORK) to PlexLibrariesStep.Unreachable,
            PlexException(PlexException.Kind.UNAUTHORIZED, 401) to PlexLibrariesStep.SignInExpired,
            PlexException(PlexException.Kind.BAD_RESPONSE) to PlexLibrariesStep.Failed,
            IOException("accounts") to PlexLibrariesStep.Failed,
        )
        for ((thrown, step) in expected) {
            error = thrown
            editor.load()
            assertEquals(step, editor.step.value)
            assertNull(editor.chosen())
        }

        error = null
        body = listing("3" to "artist")
        editor.load()
        assertEquals(PlexLibrariesStep.NoLibraries, editor.step.value)
    }
}
