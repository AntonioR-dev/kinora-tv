package it.homecinema.tv.library.parse

import it.homecinema.tv.library.model.MediaKind
import it.homecinema.tv.library.model.TitleFold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * Test cases from aos-MediaLib (NOVA), copied into `src/test/resources/library/` (see NOTICE).
 *
 * - `movie_test_cases.csv`: expected name and expected year from the file name alone. Intentional difference: for names
 *   with the year first followed by a remainder ("2001 A Space Odyssey") NOVA removes the year from the title, the F2
 *   plan (§3.2) keeps the whole title and flags the year at the start: here the title is compared without the year prefix.
 * - `scraper_test_cases.csv`: contains the TMDb titles, not those of the names. Only the kind is checked
 *   (Movie -> MOVIE, Show -> EPISODE) and that the title is not blank, on the file name (last part of the path).
 */
class NovaCsvTest {
    private val cy = 2026

    private fun lines(resource: String): List<List<String>> {
        val text = javaClass.getResourceAsStream("/library/$resource")!!.bufferedReader().readText()
        return text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split("|") }
    }

    private fun movieFailures(rows: List<List<String>>): List<String> {
        val failures = ArrayList<String>()
        for (r in rows) {
            val input = r[0]
            val expectedName = r[1]
            val expectedYear = r[2].takeIf { it != "null" }?.toInt()
            val p = MediaNameParser.parseFile(input, cy)
            var titleOk = TitleFold.fold(p.title) == TitleFold.fold(expectedName)
            if (!titleOk && expectedYear != null && p.year == expectedYear) {
                // year at the start: NOVA removes it from the title
                val prefix = "$expectedYear "
                titleOk = p.title.startsWith(prefix) && TitleFold.fold(p.title.removePrefix(prefix)) == TitleFold.fold(expectedName)
            }
            if (!titleOk || p.year != expectedYear || p.kind != MediaKind.MOVIE) {
                failures += "$input -> '${p.title}' ${p.year} ${p.kind}, expected '$expectedName' $expectedYear"
            }
        }
        return failures
    }

    @Test fun movieTestCases() {
        val rows = lines("movie_test_cases.csv")
        assertTrue(rows.size >= 30)
        val failures = movieFailures(rows)
        assertEquals("Unrecognised rows:\n" + failures.joinToString("\n"), 0, failures.size)
    }

    @Test fun scraperTestCasesKindAndNonBlankTitle() {
        val rows = lines("scraper_test_cases.csv")
        assertTrue(rows.size >= 60)
        val failures = ArrayList<String>()
        var checked = 0
        for (r in rows) {
            if (r.size >= 6 && r[5] == "skip") continue
            val name = r[0].substringAfterLast('/')
            val p = MediaNameParser.parseFile(name, cy)
            val expectedKind = if (r[1] == "Show") MediaKind.EPISODE else MediaKind.MOVIE
            checked++
            if (p.kind != expectedKind || p.title.isBlank()) {
                failures += "$name -> '${p.title}' ${p.kind}, expected $expectedKind"
            }
        }
        assertTrue(checked >= 60)
        assertEquals("Unrecognised rows:\n" + failures.joinToString("\n"), 0, failures.size)
    }

    /**
     * Rows of scraper_test_cases.csv whose expected title is the TMDb one (localised, translated or longer
     * than the file name) and therefore cannot be derived from the name alone. Key: `language|expected title`.
     * Comparing with TMDb is the job of TmdbMatcher (T5), not of the parser.
     */
    private val tmdbOnlyTitles = setOf(
        "en|Class of 1999", "en|Galactica 1980", "en|Fantasia 2000", "en|The Dinosaurs", "en|The Condor Heroes 95",
        "en|Asterix & Obelix: The Big Fight",
        "en|Star Wars: Episode I - The Phantom Menace", "en|Star Wars: Episode II - Attack of the Clones",
        "en|Star Wars: Episode III - Revenge of the Sith", "en|Star Wars",
        "fr|2001: A Space Odyssey", "fr|Le Cave se rebiffe", "fr|La soupe au canard", "fr|Zorro (2024)",
        "fr|Creation of the Gods I : Kingdom of Storms", "fr|Star Wars : Épisode IV - Un nouvel espoir",
        "fr|Wonders of the Sea 3D",
        "de|Beschütze Sie", "de|Der Gärtner", "de|Die Brücke",
        "zh|火与水：阿凡达电影制作特辑", "zh-CN|火与水：阿凡达电影制作特辑", "zh-TW|火与水：阿凡达电影制作特辑",
    )

    private fun scraperRows() = lines("scraper_test_cases.csv").filter { !(it.size >= 6 && it[5] == "skip") }

    private fun titleMatches(r: List<String>): Boolean =
        TitleFold.fold(MediaNameParser.parseFile(r[0].substringAfterLast('/'), cy).title) == TitleFold.fold(r[2])

    @Test fun scraperTestCasesSameTitleWhenDerivable() {
        val rows = scraperRows()
        val unexpected = rows.filter { !titleMatches(it) && "${it[4]}|${it[2]}" !in tmdbOnlyTitles }
            .map { "${it[0]} -> expected '${it[2]}'" }
        assertEquals("Titles that diverge for no known reason:\n" + unexpected.joinToString("\n"), 0, unexpected.size)
        // most cases must match the TMDb title exactly
        assertTrue(rows.count { titleMatches(it) } >= 50)
    }

    @Ignore("French/German/Chinese-only cases and TMDb titles that differ from the name: the parser does not translate, the expected title comes from TMDb (T5).")
    @Test fun scraperTestCasesLocalisedTmdbTitles() {
        val failing = scraperRows().filter { !titleMatches(it) }.map { "${it[0]} -> expected '${it[2]}'" }
        assertEquals(failing.joinToString("\n"), 0, failing.size)
    }
}
