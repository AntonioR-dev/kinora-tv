package it.homecinema.tv.segments

import java.text.Normalizer
import java.util.regex.Pattern

/** Tells intro, recap and ending chapters apart by their title, in English, Italian, French, German and Spanish. */
object ChapterNames {
    private fun words(vararg terms: String): Pattern {
        val alternatives = terms.joinToString("|") { Pattern.quote(it) }
        return Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:$alternatives)(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
        )
    }

    private val INTRO = words(
        "intro", "opening", "op", "sigla", "sigla iniziale", "apertura", "générique", "generique",
        "vorspann", "cabecera", "entrada", "title sequence",
    )
    private val RECAP = words(
        "recap", "previously", "riassunto", "nelle puntate precedenti", "précédemment", "precedemment",
        "rückblick", "ruckblick", "zuvor", "resumen", "anteriormente",
    )

    /** "resume" alone is ambiguous in English, so it only counts as the whole title. */
    private val RECAP_WHOLE = setOf("resume", "résumé")

    /** Closing sequences: "Sigla finale", "Générique de fin", "Ending", "Outro"... never an intro. */
    private val ENDING = words(
        "finale", "fin", "ending", "outro", "closing", "end credits", "abspann", "créditos finales",
        "creditos finales", "cierre", "chiusura", "clôture", "cloture",
    )

    /** Titles that can only mean the end credits. */
    private val CREDITS = words(
        "end credits", "credits", "titoli di coda", "crediti", "sigla finale", "générique de fin", "generique de fin",
        "abspann", "nachspann", "créditos finales", "creditos finales", "ending", "outro",
    )

    /** Titles that may also name the last scene of the story. */
    private val CREDITS_WEAK = words("finale", "fin", "closing", "chiusura", "cierre", "clôture", "cloture")

    private const val WEAK_MAX_MS = 180_000L

    /**
     * True if the chapter is named like end credits. An ambiguous title only counts for the file's last chapter
     * ([isLast]) when it lasts at most 3 minutes.
     */
    fun isEnding(name: String?, isLast: Boolean, lengthMs: Long): Boolean {
        // "Opening Credits" is an intro.
        if (name.isNullOrBlank() || kindOf(name) != null) return false
        val text = Normalizer.normalize(name.trim(), Normalizer.Form.NFC)
        if (CREDITS.matcher(text).find()) return true
        return isLast && lengthMs <= WEAK_MAX_MS && CREDITS_WEAK.matcher(text).find()
    }

    fun kindOf(name: String?): SkipKind? {
        if (name.isNullOrBlank()) return null
        val text = Normalizer.normalize(name.trim(), Normalizer.Form.NFC)
        if (text.lowercase() in RECAP_WHOLE) return SkipKind.RECAP
        if (RECAP.matcher(text).find()) return SkipKind.RECAP
        if (ENDING.matcher(text).find()) return null
        if (INTRO.matcher(text).find()) return SkipKind.INTRO
        return null
    }
}
