package it.homecinema.tv.segments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TheIntroDbParserTest {
    @Test fun introExample() {
        val body = """{"tvdb_id":81189,"type":"tv","season":1,"episode":2,"intro":[{"start_ms":314499,"end_ms":331119}],"credits":[{"start_ms":2848744,"end_ms":null}]}"""
        assertEquals(
            Segments(listOf(SkipRange(SkipKind.INTRO, 314499, 331119)), listOf(CreditsMark(2848744, null))),
            TheIntroDbParser.parse(body),
        )
    }

    @Test fun zeroRecapMarkerIsDropped() {
        val body = """{"intro":[{"start_ms":1000,"end_ms":50000}],"recap":[{"start_ms":0,"end_ms":0}]}"""
        assertEquals(listOf(SkipRange(SkipKind.INTRO, 1000, 50000)), TheIntroDbParser.parse(body)?.skips)
    }

    @Test fun nullStartBecomesZero() {
        assertEquals(
            listOf(SkipRange(SkipKind.RECAP, 0, 40000)),
            TheIntroDbParser.parse("""{"recap":[{"start_ms":null,"end_ms":40000}]}""")?.skips,
        )
    }

    @Test fun nullEndDropsEntry() {
        assertEquals(emptyList<SkipRange>(), TheIntroDbParser.parse("""{"intro":[{"start_ms":5000,"end_ms":null}]}""")?.skips)
    }

    @Test fun endBeforeStartDropped() {
        assertEquals(emptyList<SkipRange>(), TheIntroDbParser.parse("""{"intro":[{"start_ms":9000,"end_ms":5000}]}""")?.skips)
    }

    @Test fun introThenRecapInOrder() {
        val body = """{"recap":[{"start_ms":0,"end_ms":30000}],"intro":[{"start_ms":40000,"end_ms":90000},{"start_ms":1,"end_ms":2}]}"""
        assertEquals(
            listOf(
                SkipRange(SkipKind.INTRO, 40000, 90000),
                SkipRange(SkipKind.INTRO, 1, 2),
                SkipRange(SkipKind.RECAP, 0, 30000),
            ),
            TheIntroDbParser.parse(body)?.skips,
        )
    }

    @Test fun creditsWithAnEnd() {
        val body = """{"credits":[{"start_ms":1000,"end_ms":5000}]}"""
        assertEquals(listOf(CreditsMark(1000, 5000)), TheIntroDbParser.parse(body)?.credits)
    }

    @Test fun unusableCreditsAreDropped() {
        listOf(
            """{"credits":[{"end_ms":5000}]}""",
            """{"credits":[{"start_ms":null,"end_ms":null}]}""",
            """{"credits":[{"start_ms":9000,"end_ms":9000}]}""",
            """{"credits":[{"start_ms":0,"end_ms":0}]}""",
        ).forEach { assertEquals(it, emptyList<CreditsMark>(), TheIntroDbParser.parse(it)!!.credits) }
    }

    @Test fun everyUsableCreditsEntryIsKept() {
        val body = """{"credits":[{"start_ms":null,"end_ms":1},{"start_ms":7000,"end_ms":7500},{"start_ms":8000}]}"""
        assertEquals(listOf(CreditsMark(7000, 7500), CreditsMark(8000, null)), TheIntroDbParser.parse(body)?.credits)
    }

    @Test fun validBodiesWithoutSegmentsAreEmptyNotNull() {
        assertEquals(Segments(), TheIntroDbParser.parse("""{"code":"no_submissions"}"""))
        assertEquals(Segments(), TheIntroDbParser.parse("""{"intro":[]}"""))
        assertEquals(Segments(), TheIntroDbParser.parse("{}"))
    }

    @Test fun undecodableBodiesAreNull() {
        assertNull(TheIntroDbParser.parse("not json {"))
        assertNull(TheIntroDbParser.parse(""))
        assertNull(TheIntroDbParser.parse("<html><body>Bad gateway</body></html>"))
        assertNull(TheIntroDbParser.parse("""{"intro":"oops"}"""))
        assertNull(TheIntroDbParser.parse("""{"intro":[{"start_ms":"x","end_ms":1}]}"""))
    }
}
