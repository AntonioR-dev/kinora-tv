package it.homecinema.tv.library.model

import java.text.Normalizer
import java.util.Locale

enum class MediaKind { MOVIE, EPISODE }

data class ParsedName(
    val kind: MediaKind,
    val title: String,
    val year: Int?,
    val yearConfident: Boolean,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeEnd: Int? = null,
    val tmdbId: Int? = null,
)

data class RecognizedEpisode(val file: ScannedFile, val season: Int, val episode: Int?, val episodeEnd: Int?)

sealed interface Recognized {
    val key: String

    data class Movie(
        override val key: String,
        val title: String,
        val year: Int?,
        val altTitles: List<String>,
        val tmdbId: Int?,
        val files: List<ScannedFile>,
    ) : Recognized

    data class Show(
        override val key: String,
        val title: String,
        val year: Int?,
        val altTitles: List<String>,
        val tmdbId: Int?,
        val episodes: List<RecognizedEpisode>,
    ) : Recognized
}

object TitleFold {
    /**
     * NFD without diacritical marks, lowercase, only letters and digits with single spaces.
     * Every other character (punctuation, apostrophes, symbols) separates words:
     * "Ocean's 8" -> "ocean s 8", "E.T." -> "e t". No regex: on Android they go through ICU.
     */
    fun fold(s: String): String {
        val decomposed = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        val out = StringBuilder(decomposed.length)
        var pendingSpace = false
        for (ch in decomposed) {
            when {
                Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> Unit
                Character.isLetterOrDigit(ch) -> {
                    if (pendingSpace && out.isNotEmpty()) out.append(' ')
                    pendingSpace = false
                    out.append(ch)
                }
                else -> pendingSpace = true
            }
        }
        return out.toString()
    }
}

object LibraryKeys {
    /** "m:tmdb:123" or "m:<fold>:<year|>". */
    fun movie(title: String, year: Int?, tmdbId: Int? = null): String =
        if (tmdbId != null) "m:tmdb:$tmdbId" else "m:${TitleFold.fold(title)}:${year ?: ""}"

    /** "s:tmdb:123" or "s:<fold>". */
    fun show(title: String, tmdbId: Int? = null): String =
        if (tmdbId != null) "s:tmdb:$tmdbId" else "s:${TitleFold.fold(title)}"
}
