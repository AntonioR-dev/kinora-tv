package it.homecinema.tv.ui.player

import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.TrackSpec
import java.util.Locale

/**
 * Finds a saved track ([TrackSpec]) among those of a file: the language must be the same; among
 * tracks of the same language the most similar wins (forced subtitles or not, label, channels, format).
 */
object TrackMatcher {
    /** Index in [candidates] of the track most similar to [wanted]; null if none has the same language. */
    fun best(wanted: TrackSpec, candidates: List<TrackSpec>): Int? {
        var bestIndex: Int? = null
        var bestScore = -1
        candidates.forEachIndexed { index, candidate ->
            if (normalize(candidate.language) != normalize(wanted.language)) return@forEachIndexed
            val score = score(wanted, candidate)
            if (score > bestScore) {
                bestScore = score
                bestIndex = index
            }
        }
        return bestIndex
    }

    private fun score(wanted: TrackSpec, candidate: TrackSpec): Int {
        var score = 0
        if (candidate.forced == wanted.forced) score += 8
        if (wanted.label != null && candidate.label.equals(wanted.label, ignoreCase = true)) score += 4
        if (wanted.channels != null && candidate.channels == wanted.channels) score += 2
        if (wanted.mimeType != null && candidate.mimeType == wanted.mimeType) score += 1
        return score
    }

    /** Two and three letters are one language ([LanguageCodes]); the region, if any, still counts. */
    private fun normalize(language: String?): String? {
        val primary = LanguageCodes.normalize(language) ?: return null
        val region = language.orEmpty().substringAfter('-', "").lowercase(Locale.ROOT)
        return if (region.isEmpty()) primary else "$primary-$region"
    }
}

/**
 * Update of the saved choice: only the type the user touched changes, so changing the
 * audio does not record a decision about subtitles (and vice versa).
 */
object TrackChoices {
    fun withAudio(previous: TrackChoice?, audio: TrackSpec?): TrackChoice =
        (previous ?: TrackChoice()).copy(audio = audio)

    fun withText(previous: TrackChoice?, text: TrackSpec?, off: Boolean): TrackChoice =
        (previous ?: TrackChoice()).copy(text = if (off) null else text, textOff = off)

    /** Only the subtitle delay changes; audio and subtitle choices are kept. */
    fun withDelay(previous: TrackChoice?, ms: Int): TrackChoice =
        (previous ?: TrackChoice()).copy(textDelayMs = ms)
}
