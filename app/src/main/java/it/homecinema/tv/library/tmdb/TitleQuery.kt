package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.TitleType

/** One TMDb request of a manual search. */
sealed interface TitleRequest {
    data class Text(val text: String, val year: Int? = null) : TitleRequest
    data class Id(val id: Int) : TitleRequest
}

/** Turns what the user typed into the requests to make, in the order their results are shown. Pure. */
object TitleQuery {
    /** The first year of cinema. */
    private const val MIN_YEAR = 1888

    private val SPACES = Regex("\\s+")
    private val SITE = Regex("themoviedb\\.org", RegexOption.IGNORE_CASE)
    private val SITE_ID = Regex(
        "themoviedb\\.org/(?:[a-z]{2}(?:-[a-z]{2})?/)?(movie|tv)/(\\d+)", RegexOption.IGNORE_CASE,
    )
    private val PREFIXED_ID = Regex("(?:tmdb\\s*:|id[\\s:])\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val DIGITS = Regex("\\d+")
    private val TITLE_YEAR = Regex("(.*\\S)(?:\\s*\\((\\d{4})\\)|\\s+(\\d{4}))")

    /** [fileTitle]: the title read from the file, asked with the year when only a year is typed. */
    fun requests(typed: String, type: TitleType, fileTitle: String, currentYear: Int): List<TitleRequest> {
        val text = typed.trim().replace(SPACES, " ")
        if (text.isEmpty()) return emptyList()
        val years = MIN_YEAR..currentYear + 2

        if (SITE.containsMatchIn(text)) {
            // An address of the other type names another title under the same number.
            val match = SITE_ID.find(text) ?: return emptyList()
            val wanted = if (type == TitleType.MOVIE) "movie" else "tv"
            if (!match.groupValues[1].equals(wanted, ignoreCase = true)) return emptyList()
            return listOfNotNull(idOf(match.groupValues[2]))
        }
        PREFIXED_ID.matchEntire(text)?.let { return listOfNotNull(idOf(it.groupValues[1])) }

        if (DIGITS.matches(text)) {
            val number = text.toIntOrNull()
            if (text.length == 4 && number != null && number in years) {
                return listOfNotNull(
                    fileTitle.trim().takeIf { it.isNotEmpty() }?.let { TitleRequest.Text(it, number) },
                    TitleRequest.Text(text),
                    TitleRequest.Id(number),
                )
            }
            return listOfNotNull(idOf(text), TitleRequest.Text(text))
        }

        val match = TITLE_YEAR.matchEntire(text)
        val year = match?.let { (it.groupValues[2].ifEmpty { it.groupValues[3] }).toInt() }
        if (match == null || year == null || year !in years) return listOf(TitleRequest.Text(text))
        // The text as typed too: the number may be part of the title.
        return listOf(TitleRequest.Text(match.groupValues[1], year), TitleRequest.Text(text))
    }

    private fun idOf(digits: String): TitleRequest.Id? =
        digits.toIntOrNull()?.takeIf { it > 0 }?.let { TitleRequest.Id(it) }
}
