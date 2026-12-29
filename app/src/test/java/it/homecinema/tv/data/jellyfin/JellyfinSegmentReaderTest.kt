package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.segments.CreditsMark
import it.homecinema.tv.segments.Segments
import it.homecinema.tv.segments.SkipKind
import it.homecinema.tv.segments.SkipRange
import it.homecinema.tv.source.JellyfinSource
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** All names and ids are invented. */
class JellyfinSegmentReaderTest {
    private val source = JellyfinSource("server-a", "user-a", "Test server", setOf("1"))
    private val asked = ArrayList<String>()
    private var status = 200
    private var body = answer()
    private var error: Exception? = null

    private val reader = JellyfinSegmentReader { _, path, query ->
        asked += path.joinToString("/")
        assertEquals(emptyMap<String, String>(), query)
        error?.let { throw it }
        JellyfinResponse(status, body)
    }

    private fun segment(type: String?, start: Long?, end: Long?): String = listOfNotNull(
        "\"Id\":\"s\"",
        type?.let { "\"Type\":\"$it\"" },
        start?.let { "\"StartTicks\":$it" },
        end?.let { "\"EndTicks\":$it" },
    ).joinToString(prefix = "{", postfix = "}")

    private fun answer(vararg segments: String) =
        """{"Items":[${segments.joinToString()}],"TotalRecordCount":${segments.size},"StartIndex":0}"""

    private fun read() = runBlocking { reader.read(source, "version2") }

    @Test fun asksForTheVersionWithoutAQuery() {
        read()
        assertEquals(listOf("MediaSegments/version2"), asked)
    }

    @Test fun ticksBecomeMillisecondsForEachTypeUsed() {
        body = answer(
            segment("Recap", 0, 300_000_000),
            segment("Intro", 600_000_000, 1_200_009_999),
            segment("Outro", 25_000_000_000, 26_000_000_000),
            segment("Preview", 1, 100_000),
            segment("Commercial", 1, 100_000),
            segment("Unknown", 1, 100_000),
            segment("Something new", 1, 100_000),
            segment(null, 1, 100_000),
        )
        assertEquals(
            Segments(
                listOf(SkipRange(SkipKind.RECAP, 0, 30_000), SkipRange(SkipKind.INTRO, 60_000, 120_000)),
                listOf(CreditsMark(2_500_000, 2_600_000)),
            ),
            read(),
        )
    }

    @Test fun badEntriesAreDroppedOneByOne() {
        body = answer(
            segment("Intro", null, 100_000),
            segment("Intro", 100_000, null),
            segment("Intro", -1, 100_000),
            segment("Outro", 200_000, 200_000),
            segment("Outro", 200_000, 100_000),
            segment("Recap", 100_000, 200_000),
        )
        assertEquals(Segments(listOf(SkipRange(SkipKind.RECAP, 10, 20))), read())
    }

    @Test fun noneAndNotFoundAreEmpty() {
        assertEquals(Segments(), read())
        status = 404
        body = ""
        assertEquals(Segments(), read())
    }

    @Test fun whatCannotBeToldIsNull() {
        for (code in listOf(401, 403, 500)) {
            status = code
            assertNull(read())
        }
        status = 200
        for (bad in listOf("", "[]", "{}", """{"Items":null}""", "<html>")) {
            body = bad
            assertNull(bad, read())
        }
        for (failure in listOf(IOException("x"), JellyfinException(JellyfinException.Kind.SIGN_IN), IllegalStateException())) {
            error = failure
            assertNull(read())
        }
    }

    @Test fun cancellationIsNotAnAnswer() {
        error = CancellationException()
        assertThrows(CancellationException::class.java) { read() }
    }
}
