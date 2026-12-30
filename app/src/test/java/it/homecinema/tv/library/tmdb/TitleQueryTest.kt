package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.TitleType
import it.homecinema.tv.library.tmdb.TitleRequest.Id
import it.homecinema.tv.library.tmdb.TitleRequest.Text
import org.junit.Assert.assertEquals
import org.junit.Test

class TitleQueryTest {
    private fun requests(typed: String, type: TitleType = TitleType.MOVIE, file: String = "File title") =
        TitleQuery.requests(typed, type, file, 2026)

    @Test
    fun `a title`() {
        for (type in TitleType.entries) {
            assertEquals(listOf(Text("Dune")), requests("  Dune ", type))
            assertEquals(listOf(Text("La casa")), requests("La   casa", type))
            assertEquals(emptyList<TitleRequest>(), requests("   ", type))
        }
    }

    @Test
    fun `a title with a year is asked with the year, then as typed`() {
        assertEquals(listOf(Text("Dune", 1984), Text("Dune 1984")), requests("Dune 1984"))
        assertEquals(listOf(Text("Dune", 1984), Text("Dune (1984)")), requests("Dune (1984)"))
        assertEquals(listOf(Text("Dune", 1984), Text("Dune(1984)")), requests("Dune(1984)", TitleType.SHOW))
    }

    @Test
    fun `a number that cannot be a year stays in the title`() {
        assertEquals(listOf(Text("Blade Runner 2049")), requests("Blade Runner 2049"))
        assertEquals(listOf(Text("Room 1408")), requests("Room 1408"))
    }

    @Test
    fun `four digits that can be a year`() {
        val expected = listOf(Text("File title", 1984), Text("1984"), Id(1984))
        assertEquals(expected, requests("1984"))
        assertEquals(expected, requests("1984", TitleType.SHOW))
        assertEquals(listOf(Text("1984"), Id(1984)), requests("1984", file = " "))
        // From 1888 to the year after next.
        assertEquals(3, requests("1888").size)
        assertEquals(3, requests("2028").size)
        assertEquals(listOf(Id(1887), Text("1887")), requests("1887"))
        assertEquals(listOf(Id(2029), Text("2029")), requests("2029"))
    }

    @Test
    fun `other digits are an id, then a title`() {
        assertEquals(listOf(Id(603), Text("603")), requests("603"))
        assertEquals(listOf(Id(300), Text("300")), requests("300", TitleType.SHOW))
        assertEquals(listOf(Text("99999999999")), requests("99999999999"))
    }

    @Test
    fun `an id asked for is only an id`() {
        for (typed in listOf("tmdb:603", "TMDB: 603", "id 603", "Id:603")) {
            assertEquals(typed, listOf(Id(603)), requests(typed))
        }
        assertEquals(listOf(Id(603)), requests("https://www.themoviedb.org/movie/603-the-matrix?language=it"))
        assertEquals(listOf(Id(1396)), requests("themoviedb.org/it-IT/tv/1396", TitleType.SHOW))
        assertEquals(emptyList<TitleRequest>(), requests("tmdb:99999999999"))
    }

    @Test
    fun `an address of the other type, or without an id, asks nothing`() {
        assertEquals(emptyList<TitleRequest>(), requests("themoviedb.org/tv/603"))
        assertEquals(emptyList<TitleRequest>(), requests("themoviedb.org/movie/603", TitleType.SHOW))
        assertEquals(emptyList<TitleRequest>(), requests("www.themoviedb.org"))
    }
}
