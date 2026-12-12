package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.model.TitleFold
import it.homecinema.tv.library.tmdb.MetadataLanguage
import java.util.Locale

/**
 * Alphabetical sort key: [TitleFold] without the leading article (docs/METADATA_PLAN.md §0), by metadata language.
 * it-IT (the default, as before): il, lo, la, i, gli, le, un, uno, una, the, an (followed by a space and a letter)
 * and l', un' (followed directly by a letter; the typographic apostrophe ’ works too).
 * en: the, a, an. es: el, la, los, las, un, una, unos, unas. fr: le, la, les, un, une, des, l'. de: der, die, das, ein, eine.
 * With it-IT "A" is not stripped; "I, Robot" stays under I (the article is followed by a comma).
 */
object SortKey {
    private class Articles(val words: List<String>, val elided: List<String>)

    private val ITALIAN = Articles(listOf("il", "lo", "la", "i", "gli", "le", "un", "uno", "una", "the", "an"), listOf("l", "un"))
    private val BY_LANGUAGE = mapOf(
        "en" to Articles(listOf("the", "a", "an"), emptyList()),
        "es" to Articles(listOf("el", "la", "los", "las", "un", "una", "unos", "unas"), emptyList()),
        "fr" to Articles(listOf("le", "la", "les", "un", "une", "des"), listOf("l")),
        "de" to Articles(listOf("der", "die", "das", "ein", "eine"), emptyList()),
    )

    fun of(title: String, language: String = MetadataLanguage.LEGACY): String {
        val lower = title.trim().lowercase(Locale.ROOT)
        val articles = BY_LANGUAGE[MetadataLanguage.iso639(language)] ?: ITALIAN
        val rest = afterArticle(lower, articles)
        if (rest != null) {
            val folded = TitleFold.fold(rest)
            if (folded.isNotEmpty()) return folded
        }
        return TitleFold.fold(lower)
    }

    /** Text after the leading article, or null if there is no article to strip. */
    private fun afterArticle(lower: String, articles: Articles): String? {
        for (a in articles.words) {
            if (!lower.startsWith(a)) continue
            var i = a.length
            if (i >= lower.length || lower[i] != ' ') continue
            while (i < lower.length && lower[i] == ' ') i++
            if (i < lower.length && lower[i].isLetter()) return lower.substring(i)
        }
        for (a in articles.elided) {
            if (!lower.startsWith(a)) continue
            val i = a.length
            if (i + 1 < lower.length && (lower[i] == '\'' || lower[i] == '’') && lower[i + 1].isLetter()) {
                return lower.substring(i + 1)
            }
        }
        return null
    }
}
