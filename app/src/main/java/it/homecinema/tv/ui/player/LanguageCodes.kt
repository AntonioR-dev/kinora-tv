package it.homecinema.tv.ui.player

import java.util.Locale

/** One form for every spelling of a language: "ita", "IT", "it-IT" → "it"; "ger", "deu" → "de". */
object LanguageCodes {
    /** Codes that name no language. "xx" is TMDb's "no language". */
    private val NONE = setOf("und", "mul", "mis", "zxx", "xx")

    /** The primary language of [code]; null if it names none. Unknown three-letter codes are kept as they are. */
    fun normalize(code: String?): String? {
        val lang = code?.trim()?.substringBefore('-')?.substringBefore('_')?.lowercase(Locale.ROOT) ?: return null
        return when {
            lang.isEmpty() || lang in NONE -> null
            lang == "cn" -> "zh" // TMDb's code for Cantonese
            lang.length == 3 -> TrackLabels.ISO3_TO_ISO2[lang] ?: lang
            else -> lang
        }
    }
}
