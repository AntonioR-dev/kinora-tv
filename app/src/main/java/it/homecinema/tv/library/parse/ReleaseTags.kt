package it.homecinema.tv.library.parse

import java.util.Locale

/**
 * Release tags (resolution, codec, language, source, group...) that mark where the title ends.
 *
 * Logic derived from aos-MediaLib (NOVA): `ParseUtils.GARBAGE_*`, extended with the tags used in
 * Italian collections (see NOTICE). No regex using the POSIX punctuation class: the separators are an explicit list
 * (on Android regexes go through ICU, where that class changes meaning).
 *
 * Recognition works on "words" (tokens) split by separators; the apostrophe does NOT separate
 * ("Ocean's" stays one word).
 */
object ReleaseTags {
    /** Everything that separates words, apostrophes excluded. */
    private const val SEPARATOR_CHARS = " .,;:_-+()[]{}<>!?/\\|\"~=#*&%@^`\$–—“”«»"

    fun isSeparator(c: Char): Boolean = c.isWhitespace() || SEPARATOR_CHARS.indexOf(c) >= 0

    data class Token(val text: String, val start: Int)

    fun tokenize(s: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < s.length) {
            if (isSeparator(s[i])) {
                i++
                continue
            }
            val start = i
            while (i < s.length && !isSeparator(s[i])) i++
            out.add(Token(s.substring(start, i), start))
        }
        return out
    }

    /**
     * Tags with exact case: they are words that could be part of a title written in lowercase
     * (`IT`, `HD`, `REAL`... protect the movie "It", "Real Steel").
     */
    private val EXACT_CASE: Set<String> = setOf(
        // from NOVA
        "FRENCH", "TRUEFRENCH", "DUAL", "MULTISUBS", "MULTI", "MULTi", "SUBFORCED", "SUBFORCES",
        "UNRATED", "EXTENDED", "IMAX", "COMPLETE", "PROPER", "iNTERNAL", "INTERNAL", "SUBBED",
        "ANiME", "LIMITED", "REMUX", "DCPRip", "TS", "TC", "REAL", "HD", "DDR", "WEB",
        "EN", "ENG", "FR", "ES", "IT", "NL", "VFQ", "VF", "VO", "VOF", "VOSTFR", "Eng",
        "VOST", "VFF", "VF2", "VFI", "VFSTFR",
        // added for Italian and for recent releases (ITA = Italian audio, SUBITA = Italian subtitles)
        "ITA", "iTA", "SUBITA", "SUB", "JAP", "JPN", "KOR", "GER", "SPA",
        "NF", "AMZN", "DSNP", "ATVP", "HMAX", "DV", "DoVi", "SDR", "DD", "DDP",
        "WEBDL", "WEBRip", "REPACK",
    )

    /** Case-insensitive tags (stored in lowercase). */
    private val IGNORE_CASE_SINGLE: Set<String> = setOf(
        // from NOVA
        "dvdrip", "dvdscreener", "dvdscr", "brrip", "bdrip", "minibdrip", "bluray", "hddvd", "hdrip",
        "hdlight", "webrip", "hdtv", "sdtv", "ultrahd", "mhd", "h264", "x264", "aac", "ac3", "ogm",
        "dts", "hevc", "x265", "av1", "avi", "mkv", "xvid", "divx", "wmv", "mpg", "mpeg", "flv", "f4v",
        "asf", "vob", "mp4", "mov", "dircut", "readnfo", "repack", "rerip", "multi", "remastered",
        "truefrench", "srt", "sbs", "hsbs", "sidebyside", "3d", "anaglyph", "anaglyphe", "truehd",
        "atmos", "uhd", "hdr", "dolby", "hfr", "4k", "8k",
        // additions
        "eac3", "ddp", "h265", "remux", "bdremux", "webdl", "4klight", "dovi", "hlg", "avc", "dtshd", "dtsx",
        "bits", "480", "576", "720", "1080", "2160", "4320",
    )

    /** Sequences of words (lowercase) that form a tag. */
    private val IGNORE_CASE_MULTI: List<List<String>> = listOf(
        listOf("dvd", "rip"), listOf("dvd", "scr"), listOf("br", "rip"), listOf("bd", "rip"),
        listOf("blu", "ray"), listOf("hd", "dvd"), listOf("hd", "rip"), listOf("web", "rip"),
        listOf("web", "dl"), listOf("m", "hd"), listOf("h", "264"), listOf("h", "265"),
        listOf("h", "sbs"), listOf("side", "by", "side"), listOf("top", "bottom"), listOf("top", "bot"),
        listOf("directors", "cut"), listOf("director's", "cut"), listOf("extended", "cut"),
        listOf("read", "nfo"), listOf("dts", "hd"), listOf("dts", "x"),
    )

    /** Words with a regular shape: 1080p, 1920x1080, 10bit, 6CH, hdr10plus, ddp5, aac2, cd1... */
    private val PATTERNS: List<Regex> = listOf(
        Regex("\\d{3,4}[pi]"),
        Regex("\\d{3,4}x\\d{3,4}"),
        Regex("\\d{1,2}bits?"),
        Regex("\\d{1,2}ch"),
        Regex("hdr10(?:plus)?"),
        Regex("(?:aac\\d*|ddp\\d+|dd\\d+)"),
        Regex(DISC_TOKEN),
    )

    private const val DISC_TOKEN = "(?:cd|disc|disk)\\d{1,2}"
    private val DISC_REGEX = Regex(DISC_TOKEN)

    private fun matchesAt(tokens: List<Token>, i: Int): Boolean {
        val text = tokens[i].text
        if (text in EXACT_CASE) return true
        val lower = text.lowercase(Locale.ROOT)
        if (lower in IGNORE_CASE_SINGLE) return true
        if (PATTERNS.any { it.matches(lower) }) return true
        for (seq in IGNORE_CASE_MULTI) {
            if (i + seq.size > tokens.size) continue
            var ok = true
            for (k in seq.indices) {
                if (tokens[i + k].text.lowercase(Locale.ROOT) != seq[k]) {
                    ok = false
                    break
                }
            }
            if (ok) return true
        }
        return false
    }

    /**
     * Position (character index) of the first word that is a tag, or -1.
     * The first word of the text never counts as a tag: a title cannot be empty
     * ("IT.2017" stays "IT").
     */
    fun firstTagStart(s: String): Int {
        val tokens = tokenize(s)
        for (i in 1 until tokens.size) {
            if (matchesAt(tokens, i)) return tokens[i].start
        }
        return -1
    }

    /** True if a word of the name is `cd1`, `cd2`, `disc1`, `disk1`... */
    fun hasDiscToken(name: String): Boolean =
        tokenize(name).any { DISC_REGEX.matches(it.text.lowercase(Locale.ROOT)) }

    // "trilogia" = trilogy, "collezione" = collection, "quadrilogia" = quadrilogy, "antologia" = anthology (Italian).
    private val COLLECTION_WORDS = setOf(
        "trilogy", "trilogia", "collection", "collezione", "saga", "quadrilogy", "quadrilogia",
        "ultimate", "anthology", "antologia",
    )

    /** True if the name contains a collection word (Trilogy, Collection, Saga...). */
    fun hasCollectionWord(name: String): Boolean =
        tokenize(name).any { it.text.lowercase(Locale.ROOT) in COLLECTION_WORDS }

    // "intervista"/"interviste" = interview(s) (Italian).
    private val EXTRA_WORDS = setOf(
        "trailer", "trailers", "featurette", "featurettes", "intervista", "interviste", "deleted",
    )

    /** True if the name contains an extras word (trailer, featurette, intervista = interview, deleted). */
    fun hasExtraWord(name: String): Boolean =
        tokenize(name).any { it.text.lowercase(Locale.ROOT) in EXTRA_WORDS }

    /** True if the name has the word `sample`. */
    fun hasSampleWord(name: String): Boolean =
        tokenize(name).any { it.text.equals("sample", ignoreCase = true) }
}
