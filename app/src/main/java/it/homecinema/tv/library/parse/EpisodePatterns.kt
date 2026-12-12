package it.homecinema.tv.library.parse

import java.util.Locale

/**
 * Recognition of episodes and season folders.
 *
 * Logic derived from aos-MediaLib (NOVA): `ShowUtils.patternsShowFirst` with its safeguards
 * (19xx/20xx years, `x264`/`x265`/`x720`, a year right after the number). The `foo.103` pattern stays
 * excluded as in NOVA: it protects "crime 101".
 */
object EpisodePatterns {
    /**
     * [show] is the text before the episode marker, with normalised separators (empty if the name
     * starts with S01E01). [seasonExplicit] is false when the season is not in the name ("Ep 3"): in that
     * case [season] is 1 and the caller may prefer the season folder.
     */
    data class EpisodeMatch(
        val show: String,
        val season: Int,
        val episode: Int,
        val episodeEnd: Int?,
        val seasonExplicit: Boolean = true,
    )

    data class SeasonMarker(val show: String?, val season: Int)

    // S01E01, S01E01E02, S01E01-E02, S01.E01, Stagione 1 Episodio 3, Season 2 Episode 5.
    // Season words: season (English), saison (French), stagione/stag (Italian "season"); episode words:
    // episode (English), episodio (Italian "episode").
    // The character before "s" cannot be a letter, digit or apostrophe: "Ocean's 8" is not a season.
    private val SEASON_EPISODE = Regex(
        "(?<![A-Za-z0-9'])(?:s|season|saison|stagione|stag)[ \\-]?(\\d{1,4})[ \\-]*" +
            "(?:episodio|episode|ep|e)[ \\-]?(\\d{1,4})(?!\\d)" +
            "((?:[ \\-]?(?:ep|e)[ \\-]?\\d{1,4}(?!\\d)|-\\d{1,4}(?![0-9A-Za-z]))*)",
        RegexOption.IGNORE_CASE,
    )
    private val DIGITS = Regex("\\d+")

    // 1x01, [13x07]. Episodes 264, 265, 720, 1080 are codecs or resolutions (x264, x265, x720, x1080).
    private val CROSS = Regex("(?<![A-Za-z0-9'])(\\d{1,2})x(\\d{1,3})(?![0-9A-Za-z])", RegexOption.IGNORE_CASE)
    private val NOT_EPISODES = setOf(264, 265, 720, 1080)

    // 4-digit SSEE ("Battlestar Galactica - 0208 - Final cut"): not 18xx/19xx/20xx (years), not preceded by x,
    // not season 00, not followed by a year ("Chambre 1408 (2007)"), with a separator before and after.
    private val COMPACT = Regex(
        "(.+?)\\s+(?!(?:18|19|20)\\d{2})(?!00)(?<![xX])(\\d{2})(\\d{2})(?!\\d)" +
            "(?!\\s+(?:19|20)\\d{2}(?:\\s|$))\\s+",
    )

    // "Show Ep 3", "Show Episodio 3" (Italian "episode"), "Show E03": needs some text before.
    private val WORD_ONLY = Regex(
        "(.+?)\\s+(?:episodio|episode|ep|e)\\s?(\\d{1,3})(?![0-9A-Za-z])",
        RegexOption.IGNORE_CASE,
    )

    private val SEASON_FOLDER = Regex(
        "(?:^|[\\s_\\-])(?:s|season|saison|stagione|stag)[\\s\\-]?(\\d{1,2})(?!\\d|\\s*e\\d)",
        RegexOption.IGNORE_CASE,
    )
    // "speciali" = Italian for "specials".
    private val SPECIALS = setOf("specials", "special", "speciali")

    // "puntata" = Italian for "episode" (as in a TV broadcast).
    private val EPISODE_ONLY = Regex(
        "^[\\s\\[(]*(?:(?:episodio|episode|ep|e|puntata)\\s?)?(\\d{1,3})(?![0-9A-Za-z])",
        RegexOption.IGNORE_CASE,
    )

    /** Same as the name, but with acronyms, apostrophes and separators normalised 1:1 (positions unchanged). */
    private fun prepare(name: String): String =
        NameCleaner.dotsToSpaces(NameCleaner.removeAcronymDots(NameCleaner.unifyApostrophes(name)))

    /** Like [prepare] but every separator becomes a space (1:1), for the patterns without punctuation marks. */
    private fun spaced(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) sb.append(if (ReleaseTags.isSeparator(c)) ' ' else c)
        return sb.toString()
    }

    private fun showOf(prepared: String, end: Int): String = NameCleaner.normalizeSeparators(prepared.substring(0, end))

    /** Recognises an episode in the file name (without extension). */
    fun matchFile(nameNoExt: String): EpisodeMatch? {
        val p = prepare(nameNoExt)

        // S01E01 is a strong marker: search the whole name, even after any tags.
        SEASON_EPISODE.find(p)?.let { m ->
            val season = m.groupValues[1].toInt()
            val episode = m.groupValues[2].toInt()
            val end = DIGITS.findAll(m.groupValues[3]).lastOrNull()?.value?.toInt()
            return EpisodeMatch(showOf(p, m.range.first), season, episode, end?.takeIf { it != episode })
        }

        // The weak patterns only look at the part before the tags.
        val cut = NameCleaner.cutAtGarbage(p)

        for (m in CROSS.findAll(cut)) {
            val episode = m.groupValues[2].toInt()
            if (episode in NOT_EPISODES) continue
            return EpisodeMatch(showOf(p, m.range.first), m.groupValues[1].toInt(), episode, null)
        }

        // Trailing space: the compact patterns need a separator after the number as well.
        val n = spaced(cut) + " "
        COMPACT.find(n)?.let { m ->
            val season = m.groupValues[2].toInt()
            val episode = m.groupValues[3].toInt()
            return EpisodeMatch(showOf(p, m.groups[1]!!.range.last + 1), season, episode, null)
        }

        WORD_ONLY.find(n)?.let { m ->
            return EpisodeMatch(
                showOf(p, m.groups[1]!!.range.last + 1), 1, m.groupValues[2].toInt(), null, seasonExplicit = false,
            )
        }
        return null
    }

    /** Recognises "Season 2", "Stagione 2" (Italian "Season 2"), "S02", "Alice.in.Borderland.S03.1080p..." and "Specials" (season 0). */
    fun matchSeasonFolder(folderName: String): SeasonMarker? {
        val p = prepare(folderName)
        if (NameCleaner.normalizeSeparators(p).lowercase(Locale.ROOT) in SPECIALS) return SeasonMarker(null, 0)
        val m = SEASON_FOLDER.find(p) ?: return null
        val prefix = NameCleaner.normalizeSeparators(NameCleaner.cutAtGarbage(p.substring(0, m.range.first)))
        return SeasonMarker(prefix.ifBlank { null }, m.groupValues[1].toInt())
    }

    /** "E01", "Ep 1", "Episodio 1" (Italian "Episode 1"), "01": only for files inside a season folder. */
    fun matchEpisodeOnly(nameNoExt: String): Int? {
        val m = EPISODE_ONLY.find(prepare(nameNoExt)) ?: return null
        return m.groupValues[1].toInt()
    }
}
