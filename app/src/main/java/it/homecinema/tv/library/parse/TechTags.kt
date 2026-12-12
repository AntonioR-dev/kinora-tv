package it.homecinema.tv.library.parse

import it.homecinema.tv.ui.catalog.TechInfo
import java.util.Locale

/**
 * Technical information inferred from the name of a file or folder (computed on the fly, not stored).
 * Uses the words of [ReleaseTags] and reads only from the first word that is a release tag onwards,
 * so title words ("It", "Dan"...) do not count. In F6 the player's real tracks will take precedence.
 *
 * - resolution: 2160p/UHD/4K -> "4K", "1080p", "720p";
 * - HDR (the best one): DV/DoVi -> "DV", HDR10+ -> "HDR10+", "HDR10", "HDR", "HLG";
 * - audio (the best one): "Atmos", "TrueHD", "DTS:X", "DTS-HD MA", "DTS-HD", "DTS", DDP/EAC3 -> "DD+", AC3/DD -> "DD", "AAC";
 * - channels: "7.1" or "5.1" (also from 8CH/6CH);
 * - languages (uppercase ISO 639-1): ITA -> IT, ENG -> EN, JAP/JPN -> JA, KOR -> KO, GER/DEU -> DE, SPA/ESP -> ES,
 *   FRA/FRE -> FR, DAN -> DA; after "Sub"/"Subs" the languages are subtitles; SUBITA -> IT subtitles.
 */
object TechTags {
    private val LANGS = mapOf(
        "ita" to "IT", "eng" to "EN", "jap" to "JA", "jpn" to "JA", "kor" to "KO",
        "ger" to "DE", "deu" to "DE", "spa" to "ES", "esp" to "ES", "fra" to "FR", "fre" to "FR",
        "dan" to "DA",
    )

    /** Two-letter codes: uppercase only (in lowercase they are common words). */
    private val EXACT_LANGS = mapOf("IT" to "IT", "EN" to "EN")

    // "sottotitoli" = Italian for "subtitles".
    private val SUB_WORDS = setOf("sub", "subs", "subbed", "subtitle", "subtitles", "sottotitoli")

    // From worst to best.
    private val RESOLUTIONS = listOf("720p", "1080p", "4K")
    private val HDRS = listOf("HLG", "HDR", "HDR10", "HDR10+", "DV")
    private val AUDIOS = listOf("AAC", "DD", "DD+", "DTS", "DTS-HD", "DTS-HD MA", "DTS:X", "TrueHD", "Atmos")
    private val CHANNELS = listOf("5.1", "7.1")

    /** Word ending with the 5 or the 7 of "5.1"/"7.1" ("5", "DDP5", "AAC5", "TrueHD7"...). */
    private val CHANNEL_HEAD = Regex("(?:dd|ddp|eac3|ac3|aac|dts|truehd|atmos)?([57])")
    private val DDP_N = Regex("ddp\\d*")
    private val DD_N = Regex("dd\\d+")
    private val AAC_N = Regex("aac\\d*")

    fun fromFileName(name: String): TechInfo {
        val start = ReleaseTags.firstTagStart(name)
        if (start < 0) return TechInfo.EMPTY
        val tail = name.substring(start)
        val tokens = ReleaseTags.tokenize(tail)
        val lower = tokens.map { it.text.lowercase(Locale.ROOT) }

        var resolution: String? = null
        var hdr: String? = null
        var audio: String? = null
        var channels: String? = null
        val audioLangs = LinkedHashSet<String>()
        val subLangs = LinkedHashSet<String>()
        var subMode = false

        fun next(i: Int, k: Int = 1): String? = lower.getOrNull(i + k)
        fun charAfter(i: Int): Char? = tail.getOrNull(tokens[i].start + tokens[i].text.length)

        for (i in tokens.indices) {
            val raw = tokens[i].text
            val t = lower[i]

            // Languages (also in subtitles).
            val lang = LANGS[t] ?: EXACT_LANGS[raw]
            if (lang != null) {
                if (subMode) subLangs += lang else audioLangs += lang
                continue
            }
            if (t in SUB_WORDS) {
                subMode = true
                continue
            }
            val subLang = subLangOf(t)
            if (subLang != null) {
                subLangs += subLang
                continue
            }
            subMode = false

            // Resolution.
            when (t) {
                "2160p", "2160", "4k", "uhd", "ultrahd", "4klight" -> resolution = best(RESOLUTIONS, resolution, "4K")
                "1080p", "1080i", "1080" -> resolution = best(RESOLUTIONS, resolution, "1080p")
                "720p", "720" -> resolution = best(RESOLUTIONS, resolution, "720p")
            }

            // HDR.
            when {
                t == "dv" || t == "dovi" || (t == "dolby" && next(i) == "vision") -> hdr = best(HDRS, hdr, "DV")
                t == "hdr10plus" || (t == "hdr10" && charAfter(i) == '+') -> hdr = best(HDRS, hdr, "HDR10+")
                t == "hdr10" -> hdr = best(HDRS, hdr, "HDR10")
                t == "hdr" -> hdr = best(HDRS, hdr, "HDR")
                t == "hlg" -> hdr = best(HDRS, hdr, "HLG")
            }

            // Audio.
            val a: String? = when {
                t == "atmos" -> "Atmos"
                t == "truehd" -> "TrueHD"
                t == "dtsx" || (t == "dts" && next(i) == "x") -> "DTS:X"
                t == "dtshdma" || (t == "dtshd" && next(i) == "ma") || (t == "dts" && next(i) == "hdma") ||
                    (t == "dts" && next(i) == "hd" && next(i, 2) == "ma") -> "DTS-HD MA"
                t == "dtshd" || (t == "dts" && next(i) == "hd") -> "DTS-HD"
                t == "dts" -> "DTS"
                t == "eac3" || DDP_N.matches(t) || (t == "dd" && charAfter(i) == '+') -> "DD+"
                t == "ac3" || t == "dd" || DD_N.matches(t) || (t == "dolby" && next(i) == "digital") -> "DD"
                AAC_N.matches(t) -> "AAC"
                else -> null
            }
            if (a != null) audio = best(AUDIOS, audio, a)

            // Channels.
            val ch: String? = when {
                t == "8ch" -> "7.1"
                t == "6ch" -> "5.1"
                else -> CHANNEL_HEAD.matchEntire(t)
                    ?.takeIf { next(i) == "1" || next(i) == "1ch" }
                    ?.let { "${it.groupValues[1]}.1" }
            }
            if (ch != null) channels = best(CHANNELS, channels, ch)
        }

        return TechInfo(
            resolution = resolution,
            hdr = hdr,
            audio = audio,
            channels = channels,
            audioLangs = audioLangs.toList(),
            subLangs = subLangs.toList(),
        )
    }

    /** "subita", "subsita", "subeng"... -> subtitle language. */
    private fun subLangOf(t: String): String? {
        val rest = when {
            t.startsWith("subs") -> t.substring(4)
            t.startsWith("sub") -> t.substring(3)
            else -> return null
        }
        return LANGS[rest]
    }

    private fun best(order: List<String>, current: String?, candidate: String): String =
        if (current == null || order.indexOf(candidate) > order.indexOf(current)) candidate else current
}
