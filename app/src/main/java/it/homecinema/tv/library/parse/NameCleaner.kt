package it.homecinema.tv.library.parse

import java.util.Locale

/**
 * Cleaning of file and folder names.
 *
 * Logic derived from aos-MediaLib (NOVA): `ParseUtils` (leading numbering, apostrophes, acronyms,
 * year extraction "from the right"), rewritten in Kotlin without the POSIX punctuation class.
 */
object NameCleaner {
    /** First valid year for a movie (as in NOVA). The last one is the current year + 1. */
    const val MIN_YEAR = 1906

    private val KNOWN_EXTENSIONS = setOf(
        "mkv", "avi", "mp4", "mov", "wmv", "flv", "mpg", "mpeg", "vob", "asf", "divx", "f4v",
        "ts", "m2ts", "mts", "m4v", "webm", "ogv", "ogm", "3gp", "rmvb", "iso",
    )

    private const val ASCII_PUNCT = "!\"#\$%&'()*+,-./:;<=>?@[\\]^_`{|}~"
    private const val OPENERS = "([{"

    /** Every character preceded by a backslash: valid in regex classes on both the JVM and ICU. */
    private fun escaped(chars: String): String = chars.map { "\\" + it }.joinToString("")

    private val PUNCT_CLASS = escaped(ASCII_PUNCT)
    private val PUNCT_NO_OPENER_CLASS = escaped(ASCII_PUNCT.filter { it !in OPENERS })

    // "1. Film", "1) Film", "1 - Film", "100. Film": at most 3 digits. Not "13.Years" and not "300 (2007)".
    private val LEADING_NUMBERING = Regex(
        "^(?:\\d{1,3}(?:[.)][\\s$PUNCT_CLASS]+|\\s+[$PUNCT_NO_OPENER_CLASS][$PUNCT_CLASS\\s]*))*",
    )

    // "1-Film": only for movies (for shows it clashes with "24-s01e01").
    private val LEADING_NUMBERING_DASH = Regex(
        "^(?:\\d{1,3}(?:-|\\s+[$PUNCT_NO_OPENER_CLASS][$PUNCT_CLASS\\s]*))*",
    )

    private val WHITESPACE = Regex("\\s+")
    private val PAREN_YEAR = Regex("[(\\[]\\s*((?:19|20)\\d{2})\\s*[)\\]]")
    private const val EDGE_TRIM = " \t.,;:_-"
    private const val TAIL_TRIM = " \t._-,;:([{<+"

    fun stripExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return name
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        return if (ext in KNOWN_EXTENSIONS) name.substring(0, dot) else name
    }

    /** "1. Film" -> "Film", at most 3 digits. */
    fun removeLeadingNumbering(s: String): String = LEADING_NUMBERING.replaceFirst(s, "")

    /** Like [removeLeadingNumbering] but also accepts "1-Film". Movies only. */
    fun removeLeadingNumberingDash(s: String): String = LEADING_NUMBERING_DASH.replaceFirst(s, "")

    /** Cuts at the first release tag (the first word of the text does not count). */
    fun cutAtGarbage(s: String): String {
        val idx = ReleaseTags.firstTagStart(s)
        if (idx < 0) return s
        return s.substring(0, idx).trimEnd { it.isWhitespace() || TAIL_TRIM.indexOf(it) >= 0 }
    }

    /** Typographic apostrophes -> '. */
    fun unifyApostrophes(s: String): String = s.replace('’', '\'').replace('‘', '\'')

    /** "E.T." -> "ET", "S.H.I.E.L.D." -> "SHIELD": removes the dot between two isolated capitals. The last dot stays. */
    internal fun removeAcronymDots(s: String): String {
        if (s.indexOf('.') < 0) return s
        val out = StringBuilder(s.length)
        for (i in s.indices) {
            val c = s[i]
            if (c == '.' && i >= 1 && i + 1 < s.length &&
                s[i - 1].isUpperCase() &&
                (i == 1 || !s[i - 2].isLetterOrDigit()) &&
                s[i + 1].isUpperCase() &&
                (i + 2 == s.length || s[i + 2] == '.')
            ) {
                continue
            }
            out.append(c)
        }
        return out.toString()
    }

    /** Dots and underscores to spaces, 1:1 replacement (positions do not change). */
    internal fun dotsToSpaces(s: String): String = s.replace('.', ' ').replace('_', ' ')

    private fun isDashOnly(word: String): Boolean =
        word.all { it == '-' || it == '–' || it == '—' || it == ':' || it == '|' || it == '/' }

    /**
     * Dots and underscores -> space; "E.T." -> "ET"; typographic apostrophes -> '; isolated dashes
     * (" - ") removed, those inside words stay ("Spider-Man", "9-1-1"); multiple spaces merged.
     */
    fun normalizeSeparators(s: String): String {
        val spaced = dotsToSpaces(removeAcronymDots(unifyApostrophes(s)))
        val words = spaced.split(WHITESPACE).filter { it.isNotEmpty() && !isDashOnly(it) }
        return words.joinToString(" ").trim { EDGE_TRIM.indexOf(it) >= 0 || it.isWhitespace() }
    }

    /**
     * Removes bracketed groups (round, square, curly, angle) detached from the word
     * (preceded by a space or at the start of the text). "OVNI(s)" is left as it is.
     */
    fun removeDetachedBrackets(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if ((c == '(' || c == '[' || c == '{' || c == '<') && (i == 0 || s[i - 1].isWhitespace())) {
                var j = i + 1
                while (j < s.length && s[j] != ')' && s[j] != ']' && s[j] != '}' && s[j] != '>') j++
                if (j < s.length && j > i + 1) {
                    i = j + 1
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    fun isValidYear(year: Int, currentYear: Int): Boolean = year in MIN_YEAR..(currentYear + 1)

    /**
     * Result of [extractYear]. [title] is already cleaned (tags cut, separators normalised).
     * With [yearAtStart] the title is whole, year included ("2001 A Space Odyssey").
     */
    data class YearSplit(val title: String, val year: Int?, val confident: Boolean, val yearAtStart: Boolean)

    /**
     * Splits title and year from a name without extension and without leading numbering.
     * 1) `(YYYY)` or `[YYYY]` = confident year, whatever follows is discarded;
     * 2) otherwise 4 isolated digits searched from the right in the part before the tags, year not confident;
     *    at the start with a remainder of at least 2 characters: whole title and `yearAtStart`; shorter
     *    remainder: the number is the title ("1917", "2012"). Valid years: 1906 ... current year + 1.
     */
    fun extractYear(s: String, currentYear: Int): YearSplit {
        var work = unifyApostrophes(s)
        var sure: Int? = null
        for (m in PAREN_YEAR.findAll(work)) {
            val y = m.groupValues[1].toInt()
            if (!isValidYear(y, currentYear)) continue
            val before = work.substring(0, m.range.first)
            if (before.none { it.isLetterOrDigit() }) continue
            work = before
            sure = y
            break
        }
        val full = normalizeSeparators(removeDetachedBrackets(normalizeSeparators(work)))
        val cut = normalizeSeparators(cutAtGarbage(full))
        if (sure != null) return YearSplit(cut, sure, confident = true, yearAtStart = false)
        val found = backwardYear(cut, currentYear)
        if (found.year != null || found.yearAtStart) return found
        // No year before the tags: look for it in the rest of the name ("Film.Name.iTA.2019.1080p"), not confident.
        // The title does not change; the candidates must start after the cut point.
        if (cut.length < full.length) {
            for ((start, value) in isolatedFourDigitRuns(full).asReversed()) {
                if (start >= cut.length && isValidYear(value, currentYear)) {
                    return YearSplit(cut, value, confident = false, yearAtStart = false)
                }
            }
        }
        return found
    }

    private fun backwardYear(work: String, currentYear: Int): YearSplit {
        val candidates = isolatedFourDigitRuns(work)
        for ((start, value) in candidates.asReversed()) {
            if (!isValidYear(value, currentYear)) continue
            if (start >= 2) {
                val before = normalizeSeparators(work.substring(0, start))
                if (before.isNotEmpty()) return YearSplit(before, value, confident = false, yearAtStart = false)
            } else if (start == 0) {
                val remainder = normalizeSeparators(work.substring(4))
                if (remainder.length >= 2) return YearSplit(work, value, confident = false, yearAtStart = true)
            }
            break
        }
        return YearSplit(work, null, confident = false, yearAtStart = false)
    }

    /** (position, value) of the runs of exactly 4 digits not attached to letters or other digits. */
    private fun isolatedFourDigitRuns(s: String): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i < s.length) {
            if (!s[i].isDigit()) {
                i++
                continue
            }
            val start = i
            while (i < s.length && s[i].isDigit()) i++
            val prevOk = start == 0 || !s[start - 1].isLetter()
            val nextOk = i >= s.length || !s[i].isLetter()
            if (i - start == 4 && prevOk && nextOk) out.add(start to s.substring(start, i).toInt())
        }
        return out
    }

    /** All lowercase -> only the first letter capitalised ("black bag" -> "Black bag"). */
    fun displayTitle(clean: String): String {
        if (clean.isEmpty() || clean != clean.lowercase(Locale.ROOT)) return clean
        val idx = clean.indexOfFirst { it.isLetter() }
        if (idx < 0) return clean
        return clean.substring(0, idx) + clean[idx].uppercaseChar() + clean.substring(idx + 1)
    }
}
