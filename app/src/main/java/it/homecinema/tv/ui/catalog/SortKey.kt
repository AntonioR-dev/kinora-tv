package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.model.TitleFold
import java.util.Locale

/**
 * Alphabetical sort key: [TitleFold] without the leading article (docs/METADATA_PLAN.md §0).
 * Articles: il, lo, la, i, gli, le, un, uno, una, the, an (followed by a space and a letter)
 * and l', un' (followed directly by a letter; the typographic apostrophe ’ works too).
 * "A" is not stripped; "I, Robot" stays under I (the article is followed by a comma).
 */
object SortKey {
    private val WORD_ARTICLES = listOf("il", "lo", "la", "i", "gli", "le", "un", "uno", "una", "the", "an")
    private val ELIDED_ARTICLES = listOf("l", "un")

    fun of(title: String): String {
        val lower = title.trim().lowercase(Locale.ROOT)
        val rest = afterArticle(lower)
        if (rest != null) {
            val folded = TitleFold.fold(rest)
            if (folded.isNotEmpty()) return folded
        }
        return TitleFold.fold(lower)
    }

    /** Text after the leading article, or null if there is no article to strip. */
    private fun afterArticle(lower: String): String? {
        for (a in WORD_ARTICLES) {
            if (!lower.startsWith(a)) continue
            var i = a.length
            if (i >= lower.length || lower[i] != ' ') continue
            while (i < lower.length && lower[i] == ' ') i++
            if (i < lower.length && lower[i].isLetter()) return lower.substring(i)
        }
        for (a in ELIDED_ARTICLES) {
            if (!lower.startsWith(a)) continue
            val i = a.length
            if (i + 1 < lower.length && (lower[i] == '\'' || lower[i] == '’') && lower[i + 1].isLetter()) {
                return lower.substring(i + 1)
            }
        }
        return null
    }
}
