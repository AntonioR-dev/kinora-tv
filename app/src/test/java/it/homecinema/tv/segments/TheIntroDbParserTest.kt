package it.homecinema.tv.segments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TheIntroDbParserTest {
    @Test fun introExample() {
        val body = """{"tvdb_id":81189,"type":"tv","season":1,"episode":2,"intro":[{"start_ms":314499,"end_ms":331119}],"credits":[{"start_ms":2848744,"end_ms":null}]}"""
        assertEquals(listOf(SkipRange(SkipKind.INTRO, 314499, 331119)), TheIntroDbParser.parse(body))
    }

    @Test fun zeroRecapMarkerIsDropped() {
        val body = """{"intro":[{"start_ms":1000,"end_ms":50000}],"recap":[{"start_ms":0,"end_ms":0}]}"""
        assertEquals(listOf(SkipRange(SkipKind.INTRO, 1000, 50000)), TheIntroDbParser.parse(body))
    }

    @Test fun nullStartBecomesZero() {
        assertEquals(
            listOf(SkipRange(SkipKind.RECAP, 0, 40000)),
            TheIntroDbParser.parse("""{"recap":[{"start_ms":null,"end_ms":40000}]}"""),
        )
    }

    @Test fun nullEndDropsEntry() {
        assertEquals(emptyList<SkipRange>(), TheIntroDbParser.parse("""{"intro":[{"start_ms":5000,"end_ms":null}]}"""))
    }

    @Test fun endBeforeStartDropped() {
        assertEquals(emptyList<SkipRange>(), TheIntroDbParser.parse("""{"intro":[{"start_ms":9000,"end_ms":5000}]}"""))
    }

    @Test fun introThenRecapInOrder() {
        val body = """{"recap":[{"start_ms":0,"end_ms":30000}],"intro":[{"start_ms":40000,"end_ms":90000},{"start_ms":1,"end_ms":2}]}"""
        assertEquals(
            listOf(
                SkipRange(SkipKind.INTRO, 40000, 90000),
                SkipRange(SkipKind.INTRO, 1, 2),
                SkipRange(SkipKind.RECAP, 0, 30000),
            ),
            TheIntroDbParser.parse(body),
        )
    }

    @Test fun validBodiesWithoutSegmentsAreEmptyNotNull() {
        assertEquals(emptyList<SkipRange>(), TheIntroDbParser.parse("""{"code":"no_submissions"}"""))
        assertEquals(emptyList<SkipRange>(), TheIntroDbParser.parse("""{"intro":[]}"""))
        assertEquals(emptyList<SkipRange>(), TheIntroDbParser.parse("{}"))
    }

    @Test fun undecodableBodiesAreNull() {
        assertNull(TheIntroDbParser.parse("not json {"))
        assertNull(TheIntroDbParser.parse(""))
        assertNull(TheIntroDbParser.parse("<html><body>Bad gateway</body></html>"))
        assertNull(TheIntroDbParser.parse("""{"intro":"oops"}"""))
        assertNull(TheIntroDbParser.parse("""{"intro":[{"start_ms":"x","end_ms":1}]}"""))
    }
}
