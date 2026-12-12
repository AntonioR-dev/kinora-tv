package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.tmdb.TmdbMatcher.Pick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbMatcherTest {
    private fun c(
        id: Int,
        title: String,
        year: Int? = null,
        pop: Double = 1.0,
        original: String = title,
    ) = TmdbCandidate(id, title, original, year, pop)

    private fun ids(query: String, year: Int?, cands: List<TmdbCandidate>, show: Boolean = false) =
        TmdbMatcher.rank(query, year, cands, show).map { it.candidate.id }

    @Test fun contactBeatsContactByPopularity() {
        val cands = listOf(
            c(1, "First Contact", 1996, 50.0),
            c(2, "Contact", 1997, 35.0),
            c(3, "Contact Zero", 2012, 5.0),
            c(4, "Contacto", 2003, 90.0),
        )
        val ranked = TmdbMatcher.rank("contact", null, cands, false)
        assertEquals(2, ranked.first().candidate.id)
        assertEquals(0, ranked.first().distance)
        assertEquals(Pick.Confident(2), TmdbMatcher.pick("contact", null, ranked))
    }

    @Test fun sameDistanceMorePopularWinsForShows() {
        val cands = listOf(c(1, "Contact", 2001, 3.0), c(2, "Contact", 2020, 80.0))
        assertEquals(listOf(2, 1), ids("Contact", null, cands, show = true))
    }

    @Test fun silo() {
        val cands = listOf(
            c(1, "Silo", 2017, 2.0),
            c(2, "Silo", 2023, 120.0),
            c(3, "Silo 18", 2020, 10.0),
        )
        val ranked = TmdbMatcher.rank("Silo", null, cands, true)
        assertEquals(2, ranked.first().candidate.id)
        assertEquals(Pick.Confident(2), TmdbMatcher.pick("Silo", null, ranked))
    }

    @Test fun acronymBeforeTheColon() {
        val cands = listOf(
            c(226637, "High Potential", 2024, 40.0),
            c(112738, "HPI : Haut Potentiel Intellectuel", 2021, 20.0),
        )
        val ranked = TmdbMatcher.rank("HPI", null, cands, true)
        assertEquals(112738, ranked.first().candidate.id)
        assertEquals(0, ranked.first().distance)
    }

    @Test fun titleAfterTheColon() {
        val cands = listOf(c(1, "Blood", 2010, 90.0), c(2, "Outlander: Blood of My Blood", 2025, 10.0))
        val ranked = TmdbMatcher.rank("Blood of My Blood", null, cands, true)
        assertEquals(2, ranked.first().candidate.id)
        assertEquals(0, ranked.first().distance)
    }

    @Test fun titleAfterTheDash() {
        val cands = listOf(c(1, "Blood", 2010, 90.0), c(2, "Outlander - Blood of My Blood", 2025, 10.0))
        assertEquals(2, ids("Blood of My Blood", null, cands, show = true).first())
    }

    @Test fun trailingRomanNumeral() {
        val cands = listOf(
            c(51888, "The Robot Chicken: Star Wars Episode III", 2010, 10.0),
            c(1895, "Star Wars: Episode III - Revenge of the Sith", 2005, 40.0, "Star Wars: Episode III - Revenge of the Sith"),
        )
        val ranked = TmdbMatcher.rank("Star Wars III", null, cands, false)
        assertEquals(1895, ranked.first().candidate.id)
        assertEquals(Pick.Confident(1895), TmdbMatcher.pick("Star Wars III", null, ranked))
    }

    @Test fun romanNumeralDoesNotTouchAnExactMatch() {
        val cands = listOf(c(1, "Henry IV", 1597, 1.0), c(2, "Henry IV Part Two", 1600, 99.0))
        val ranked = TmdbMatcher.rank("Henry IV", null, cands, false)
        assertEquals(1, ranked.first().candidate.id)
        assertEquals(0, ranked.first().distance)
    }

    @Test fun yearEqualOrPlusMinusOneIsNotPenalized() {
        val cands = listOf(
            c(1, "Contact", 1990, 90.0),
            c(2, "Contact", 1996, 10.0),
            c(3, "Contact", 1997, 5.0),
            c(4, "Contact", 1998, 4.0),
        )
        val ranked = TmdbMatcher.rank("contact", 1997, cands, false)
        assertEquals(listOf(0, 0, 0, 5), ranked.map { it.distance })
        assertEquals(1, ranked.last().candidate.id)
        // the year in the query disables the remakes rule: on ties popularity wins
        assertEquals(listOf(2, 3, 4, 1), ranked.map { it.candidate.id })
    }

    @Test fun remakesWithoutYearOldestWins() {
        val cands = listOf(
            c(2, "Les 101 Dalmatiens", 1996, 80.0),
            c(1, "Les 101 Dalmatiens", 1961, 20.0),
        )
        assertEquals(listOf(1, 2), ids("Les 101 Dalmatiens", null, cands))
        assertEquals(listOf(2, 1), ids("Les 101 Dalmatiens", 1996, cands))   // with the year, the year decides
        assertEquals(listOf(2, 1), ids("Les 101 Dalmatiens", null, cands, show = true)) // never for shows
    }

    @Test fun remakesRuleDoesNotApplyToShortTitles() {
        val cands = listOf(c(2, "X", 2022, 80.0), c(1, "X", 1990, 20.0))
        assertEquals(listOf(2, 1), ids("X", null, cands))
        val num = listOf(c(2, "1984", 1984, 5.0), c(1, "1984", 2020, 50.0))
        assertEquals(listOf(1, 2), ids("1984", null, num))
    }

    @Test fun apostrophesAreComparedFolded() {
        val ranked = TmdbMatcher.rank("Ocean’s 8", null, listOf(c(1, "Ocean's 8", 2018)), false)
        assertEquals(0, ranked.single().distance)
    }

    @Test fun lowWhenNoResultIsSatisfactory() {
        val cands = (1..7).map { c(it, "Something completely different $it", 2000 + it, it.toDouble()) }
        val ranked = TmdbMatcher.rank("xyzzy plugh", null, cands, false)
        val pick = TmdbMatcher.pick("xyzzy plugh", null, ranked)
        assertTrue(pick is Pick.Low)
        assertEquals(5, (pick as Pick.Low).ids.size)
        assertEquals(ranked.first().candidate.id, pick.ids.first())
    }

    @Test fun lowIfTheFirstIsNotDistinctFromTheSecond() {
        val cands = listOf(c(1, "Contacs", 2000, 10.0), c(2, "Contacz", 2001, 5.0)) // both at distance 1
        val pick = TmdbMatcher.pick("Contact", null, TmdbMatcher.rank("Contact", null, cands, false))
        assertTrue(pick is Pick.Low)
    }

    @Test fun confidentWithSmallDistanceAndDistinctFirst() {
        val cands = listOf(c(1, "Contacs", 2000, 10.0), c(2, "Contact Zero Hour Extra", 2001, 50.0))
        assertEquals(Pick.Confident(1), TmdbMatcher.pick("Contact", null, TmdbMatcher.rank("Contact", null, cands, false)))
    }

    @Test fun noResultsGivesNone() {
        assertEquals(Pick.None, TmdbMatcher.pick("something", null, TmdbMatcher.rank("something", null, emptyList(), false)))
    }

    @Test fun levenshtein() {
        assertEquals(0, TmdbMatcher.levenshtein("", ""))
        assertEquals(3, TmdbMatcher.levenshtein("abc", ""))
        assertEquals(3, TmdbMatcher.levenshtein("", "abc"))
        assertEquals(3, TmdbMatcher.levenshtein("kitten", "sitting"))
        assertEquals(1, TmdbMatcher.levenshtein("contact", "contacs"))
        assertEquals(0, TmdbMatcher.levenshtein("silo", "silo"))
    }
}
