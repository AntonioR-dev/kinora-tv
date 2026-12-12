package it.homecinema.tv.library.tmdb

import java.util.Locale

/**
 * Language of the TMDb metadata (titles, overviews, genres, logos, certifications...), as a BCP-47 tag
 * such as `it-IT`. Pure helpers, no Android classes. Metadata saved before the setting existed carries no
 * language: it was always [LEGACY].
 */
object MetadataLanguage {
    /** The language of all the metadata saved before this setting existed. */
    const val LEGACY = "it-IT"

    /** Fallback when the UI language is not supported. */
    const val ENGLISH = "en-US"

    /** Saved value meaning "same as the interface". */
    const val SYSTEM = "system"

    /** A supported language: [tag] goes to TMDb, [nativeName] is shown as is and never translated. */
    data class Option(val tag: String, val nativeName: String)

    val SUPPORTED: List<Option> = listOf(
        Option("it-IT", "Italiano"),
        Option(ENGLISH, "English"),
        Option("es-ES", "Español"),
        Option("de-DE", "Deutsch"),
        Option("fr-FR", "Français"),
    )

    private val tags = SUPPORTED.map { it.tag }

    fun isSupported(tag: String?): Boolean = tag != null && tag in tags

    /** ISO 639-1 part of [tag] (`it-IT` -> `it`), lowercase. */
    fun iso639(tag: String): String = tag.substringBefore('-').lowercase(Locale.ROOT)

    /** Region part of [tag] (`it-IT` -> `IT`), uppercase; falls back to the language itself when there is none. */
    fun region(tag: String): String =
        tag.substringAfter('-', "").uppercase(Locale.ROOT).ifEmpty { iso639(tag).uppercase(Locale.ROOT) }

    /**
     * The supported tag closest to the UI [locale] (the language the interface really shows, see
     * `AppLanguages.effectiveLocale`): same language, else [ENGLISH].
     */
    fun fromUiLocale(locale: Locale): String {
        val lang = locale.language.lowercase(Locale.ROOT)
        return tags.firstOrNull { iso639(it) == lang } ?: ENGLISH
    }

    /** The tag to use for a saved [choice] ([SYSTEM], a supported tag, or anything else = system). */
    fun effective(choice: String?, uiLocale: Locale): String =
        if (isSupported(choice)) choice!! else fromUiLocale(uiLocale)

    /**
     * Language of the one retry of a search that was not confident: the language the interface really shows
     * (resolved from [uiLocale]), but only when it differs from the [chosen] one. Null when the chosen language
     * already is the interface language: there is nothing different to try.
     */
    fun searchFallback(chosen: String, uiLocale: Locale): String? =
        fromUiLocale(uiLocale).takeIf { it != chosen }
}
