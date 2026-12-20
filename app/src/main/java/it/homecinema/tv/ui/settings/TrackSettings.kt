package it.homecinema.tv.ui.settings

import it.homecinema.tv.ui.player.LanguageCodes
import java.util.Locale

/** When subtitles appear; OK goes through the values in this order. */
enum class SubMode(val stored: String) {
    FILE("file"),
    AUTO("auto"),
    ALWAYS("always"),
    FORCED("forced"),
    ;

    fun next(): SubMode = entries[(ordinal + 1) % entries.size]
}

/** Audio and subtitle preferences of a profile (docs/SETTINGS_PLAN.md). The defaults leave the file in charge. */
data class TrackSettings(
    /** [AUDIO_FILE], [ORIGINAL] or one of [LANGUAGES]. */
    val audioLang: String = AUDIO_FILE,
    val subMode: SubMode = SubMode.FILE,
    /** [SUB_UI] or one of [LANGUAGES]. */
    val subLang: String = SUB_UI,
) {
    /** The audio language to ask for, given the title's [original] one; null = as in the file. */
    fun audioLanguage(original: String?): String? = when (audioLang) {
        AUDIO_FILE -> null
        ORIGINAL -> LanguageCodes.normalize(original)
        else -> audioLang
    }

    /** The subtitle language in effect, given the language of the interface. */
    fun subtitleLanguage(interfaceLanguage: String): String = if (subLang == SUB_UI) interfaceLanguage else subLang

    companion object {
        const val AUDIO_FILE = "file"
        const val ORIGINAL = "original"
        const val SUB_UI = "ui"

        /** The languages offered, in the order of the lists. */
        val LANGUAGES = listOf("it", "en", "es", "de", "fr", "ja")

        /** Missing or unknown values fall back to the default. */
        fun fromStored(audioLang: String?, subMode: String?, subLang: String?) = TrackSettings(
            audioLang = audioLang?.takeIf { it == ORIGINAL || it in LANGUAGES } ?: AUDIO_FILE,
            subMode = SubMode.entries.firstOrNull { it.stored == subMode } ?: SubMode.FILE,
            subLang = subLang?.takeIf { it in LANGUAGES } ?: SUB_UI,
        )
    }
}

/** Names of languages in the interface language; no name is written in the string resources. */
object LanguageNames {
    /** As written inside a sentence: "italiano" in Italian, "German" in English. */
    fun inSentence(code: String, ui: Locale): String = Locale.forLanguageTag(code).getDisplayLanguage(ui)

    /** As written on its own, capitalized. */
    fun standalone(code: String, ui: Locale): String = inSentence(code, ui).replaceFirstChar { it.titlecase(ui) }
}
