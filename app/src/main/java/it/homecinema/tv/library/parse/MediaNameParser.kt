package it.homecinema.tv.library.parse

import it.homecinema.tv.library.model.MediaKind
import it.homecinema.tv.library.model.ParsedName

/**
 * From the name of a file or folder to the title (see docs/LIBRARY_PLAN.md §3.2).
 *
 * Logic derived from aos-MediaLib (NOVA): `ParseUtils`, `ShowUtils`, `TvShow*Matcher`, `Movie*Matcher`
 * (see NOTICE). No regex using the POSIX punctuation class.
 */
object MediaNameParser {
    // {tmdb-123}, [tmdbid-123], (tmdb=123): Jellyfin/Plex convention to pin the id.
    private val TMDB_ID = Regex("[\\[{(]\\s*tmdb(?:id)?\\s*[-=:]?\\s*(\\d{1,9})\\s*[\\]})]", RegexOption.IGNORE_CASE)

    // [imdbid-tt123]: removed from the title, it is not needed.
    private val IMDB_ID = Regex("[\\[{(]\\s*imdb(?:id)?\\s*[-=:]?\\s*tt\\d+\\s*[\\]})]", RegexOption.IGNORE_CASE)

    private data class Stripped(val name: String, val tmdbId: Int?)

    private fun stripIds(name: String): Stripped {
        val id = TMDB_ID.find(name)?.groupValues?.get(1)?.toIntOrNull()
        val clean = IMDB_ID.replace(TMDB_ID.replace(name, " "), " ")
        return Stripped(clean, id)
    }

    /** File name, with or without a video extension. */
    fun parseFile(fileName: String, currentYear: Int): ParsedName =
        parse(NameCleaner.stripExtension(fileName), currentYear, folder = false)

    /**
     * Folder name. With a season marker ("Stagione 2" = "Season 2", "Show S03 1080p...") the kind is EPISODE
     * and the title is the text before the marker (it may be empty).
     */
    fun parseFolder(folderName: String, currentYear: Int): ParsedName =
        parse(folderName, currentYear, folder = true)

    private fun parse(nameNoExt: String, currentYear: Int, folder: Boolean): ParsedName {
        val (name, tmdbId) = stripIds(nameNoExt)

        if (folder) {
            EpisodePatterns.matchSeasonFolder(name)?.let { marker ->
                val split = showTitle(marker.show.orEmpty(), currentYear)
                return ParsedName(
                    MediaKind.EPISODE, NameCleaner.displayTitle(split.title), split.year, split.confident,
                    season = marker.season, tmdbId = tmdbId,
                )
            }
        }

        EpisodePatterns.matchFile(name)?.let { m ->
            val split = showTitle(m.show, currentYear)
            return ParsedName(
                MediaKind.EPISODE, NameCleaner.displayTitle(split.title), split.year, split.confident,
                season = if (m.seasonExplicit) m.season else null,
                episode = m.episode, episodeEnd = m.episodeEnd, tmdbId = tmdbId,
            )
        }

        val split = NameCleaner.extractYear(movieNumbering(name), currentYear)
        return ParsedName(
            MediaKind.MOVIE, NameCleaner.displayTitle(split.title), split.year, split.confident, tmdbId = tmdbId,
        )
    }

    /** Title text of a show: leading numbering (without the dash variant) and year. */
    private fun showTitle(show: String, currentYear: Int): NameCleaner.YearSplit =
        NameCleaner.extractYear(keepIfLetters(show, NameCleaner.removeLeadingNumbering(show)), currentYear)

    /** For movies: "1. Film", "100. Toy Story 3", then "1-Film", "19-LES.101.DALMATIENS". */
    private fun movieNumbering(s: String): String {
        val first = keepIfLetters(s, NameCleaner.removeLeadingNumbering(s))
        return keepIfLetters(first, NameCleaner.removeLeadingNumberingDash(first))
    }

    /** If removing the numbering leaves text without letters ("9-1-1" -> "1"), keep the original. */
    private fun keepIfLetters(original: String, stripped: String): String =
        if (stripped.any { it.isLetter() }) stripped else original
}
