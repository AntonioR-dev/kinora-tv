package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.TitleType
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowMeta
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TitleSearchTest {
    private class FakeApi : TmdbApi {
        val calls = ArrayList<String>()
        var results: Map<String, List<Int>> = emptyMap()
        var missing = emptySet<Int>()
        var error: Exception? = null
        var idError: Exception? = null

        private fun search(kind: String, query: String, year: Int?): List<TmdbCandidate> {
            calls += "$kind:$query:${year ?: ""}"
            error?.let { throw it }
            return results["$query:${year ?: ""}"].orEmpty()
                .map { TmdbCandidate(it, "T$it", "O$it", 2000, 1.0, overview = "Plot $it", posterPath = "/$it.jpg") }
        }

        override suspend fun searchMovies(query: String, year: Int?) = search("movies", query, year)
        override suspend fun searchShows(query: String, year: Int?) = search("shows", query, year)

        override suspend fun movie(id: Int, nowMs: Long): MovieMeta {
            calls += "movie:$id"
            (idError ?: error)?.let { throw it }
            if (id in missing) throw TmdbException.NotFound()
            return MovieMeta(id, "M$id", null, null, "1999-03-31", null, emptyList(), "/m.jpg", null, emptyList(), null, nowMs)
        }

        override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails {
            calls += "show:$id:${seasons.size}"
            error?.let { throw it }
            if (id in missing) throw TmdbException.NotFound()
            val meta = ShowMeta(id, "S$id", null, "Plot", 2008, emptyList(), null, null, emptyList(), emptyList(), nowMs)
            return ShowDetails(meta, emptyList())
        }
    }

    private val api = FakeApi()
    private val search = TitleSearch({ api }, { 1L }, { 2026 })

    private suspend fun hits(typed: String, type: TitleType = TitleType.MOVIE) =
        (search.search(type, typed, "File") as SearchOutcome.Found).hits

    @Test
    fun `movies search movies and shows search shows`() = runTest {
        api.results = mapOf("Dune:1984" to listOf(1), "Dune 1984:" to listOf(2))
        assertEquals(listOf(1, 2), hits("Dune 1984").map { it.id })
        assertEquals(listOf("movies:Dune:1984", "movies:Dune 1984:"), api.calls)
        api.calls.clear()
        hits("Dune 1984", TitleType.SHOW)
        assertEquals(listOf("shows:Dune:1984", "shows:Dune 1984:"), api.calls)
    }

    @Test
    fun `an id gives the title, with its data`() = runTest {
        assertEquals(TitleHit(603, "M603", 1999, null, "/m.jpg", foundById = true), hits("tmdb:603").single())
        assertEquals(TitleHit(1396, "S1396", 2008, "Plot", null, foundById = true), hits("id 1396", TitleType.SHOW).single())
        // No season is downloaded for a search.
        assertEquals(listOf("movie:603", "show:1396:0"), api.calls)
    }

    @Test
    fun `each title once, the first place kept`() = runTest {
        api.results = mapOf("File:1984" to listOf(5, 1984), "1984:" to listOf(1984, 6, 5))
        val found = hits("1984")
        assertEquals(listOf(5, 1984, 6), found.map { it.id })
        assertEquals(listOf(false, true, false), found.map { it.foundById })
    }

    @Test
    fun `at most twenty, and the title asked by id is among them`() = runTest {
        api.results = mapOf("File:1984" to (1..30).toList())
        val found = hits("1984")
        assertEquals((1..19).toList() + 1984, found.map { it.id })
        api.results = mapOf("Dune:" to (1..30).toList())
        assertEquals(20, hits("Dune").size)
    }

    @Test
    fun `an id that does not exist is skipped`() = runTest {
        api.missing = setOf(603)
        api.results = mapOf("603:" to listOf(7))
        assertEquals(listOf(7), hits("603").map { it.id })
        assertEquals(emptyList<TitleHit>(), hits("tmdb:603"))
    }

    @Test
    fun `a request that fails keeps what the others found, unless the key is rejected`() = runTest {
        api.results = mapOf("603:" to listOf(7))
        api.idError = TmdbException.Server(500)
        assertEquals(listOf(7), hits("603").map { it.id })
        api.results = emptyMap()
        assertEquals(SearchOutcome.Unreachable, search.search(TitleType.MOVIE, "603", "File"))
        api.results = mapOf("603:" to listOf(7))
        api.idError = TmdbException.Unauthorized()
        assertEquals(SearchOutcome.InvalidKey, search.search(TitleType.MOVIE, "603", "File"))
    }

    @Test
    fun `a year that finds nothing is dropped`() = runTest {
        api.results = mapOf("Dune:" to listOf(3))
        assertEquals(listOf(3), hits("Dune 1985").map { it.id })
        assertEquals(listOf("movies:Dune:1985", "movies:Dune 1985:", "movies:Dune:"), api.calls)
        api.calls.clear()
        api.results = mapOf("Dune 1985:" to listOf(4))
        assertEquals(listOf(4), hits("Dune 1985").map { it.id })
        assertEquals(2, api.calls.size)
    }

    @Test
    fun `the file's own title of digits comes before the id`() = runTest {
        api.results = mapOf("300:" to listOf(1))
        assertEquals(listOf(300, 1), hits("300").map { it.id })
        val automatic = search.search(TitleType.MOVIE, "300", "300", automatic = true) as SearchOutcome.Found
        assertEquals(listOf(1, 300), automatic.hits.map { it.id })
    }

    @Test
    fun `each error has its outcome`() = runTest {
        val cases = listOf(
            TmdbException.Unauthorized() to SearchOutcome.InvalidKey,
            TmdbException.Network("x") to SearchOutcome.Unreachable,
            TmdbException.Server(500) to SearchOutcome.Unreachable,
            TmdbException.RateLimited(1) to SearchOutcome.Unreachable,
        )
        for ((error, expected) in cases) {
            api.error = error
            assertEquals(expected, search.search(TitleType.MOVIE, "Dune", "File"))
            assertEquals(expected, search.search(TitleType.MOVIE, "tmdb:1", "File"))
        }
        assertEquals(SearchOutcome.NoKey, TitleSearch({ null }, { 1L }, { 2026 }).search(TitleType.MOVIE, "Dune", "File"))
    }

    @Test
    fun `a cancellation is not turned into an outcome`() = runTest {
        api.error = CancellationException("stop")
        try {
            search.search(TitleType.MOVIE, "Dune", "File")
            fail()
        } catch (e: CancellationException) {
            assertTrue(api.calls.isNotEmpty())
        }
    }
}
