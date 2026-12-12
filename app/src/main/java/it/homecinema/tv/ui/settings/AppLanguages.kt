package it.homecinema.tv.ui.settings

import java.util.Locale

/** One selectable UI language: [tag] is a BCP-47 tag, [nativeName] is shown as is and never translated. */
data class AppLanguage(val tag: String, val nativeName: String)

/**
 * The single list of UI languages. To add one: add a line here and a `values-<lang>` folder.
 * "System" is not in the list: it is the saved value [SYSTEM] and its label is a translated string.
 */
object AppLanguages {
    /** Saved value meaning "follow the device language". */
    const val SYSTEM = "system"

    private val RELEASE = listOf(
        AppLanguage("en", "English"),
        AppLanguage("it", "Italiano"),
        AppLanguage("es", "Español"),
        AppLanguage("de", "Deutsch"),
        AppLanguage("fr", "Français"),
    )

    /** Debug builds only: pseudo-locales to try long text (en-XA) and right-to-left layout (ar-XB). */
    private val DEBUG_ONLY = listOf(
        AppLanguage("en-XA", "Pseudo (en-XA)"),
        AppLanguage("ar-XB", "Pseudo RTL (ar-XB)"),
    )

    fun available(debug: Boolean): List<AppLanguage> = if (debug) RELEASE + DEBUG_ONLY else RELEASE

    /**
     * The locale to apply for a [saved] value, or null to follow the system (null, [SYSTEM], blank,
     * or a tag that is not in [languages], e.g. a pseudo-locale saved by a debug build).
     */
    fun resolve(saved: String?, languages: List<AppLanguage>): Locale? {
        if (saved.isNullOrBlank() || saved == SYSTEM) return null
        val match = languages.firstOrNull { it.tag == saved } ?: return null
        return Locale.forLanguageTag(match.tag)
    }

    /**
     * The locale of the language the interface really shows: the saved one if it is in [languages]; with
     * "System" (or an unknown value) the available language closest to [systemLocale], else English.
     * Unlike Locale.getDefault() it ignores device languages the app has no translation for.
     */
    fun effectiveLocale(saved: String?, systemLocale: Locale, languages: List<AppLanguage>): Locale =
        resolve(saved, languages)
            ?: languages.firstOrNull { Locale.forLanguageTag(it.tag).language == systemLocale.language }
                ?.let { Locale.forLanguageTag(it.tag) }
            ?: Locale.ENGLISH
}
