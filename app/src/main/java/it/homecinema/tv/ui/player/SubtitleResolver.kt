package it.homecinema.tv.ui.player

import it.homecinema.tv.ui.settings.SubMode

/** A subtitle track of the file, as far as choosing one is concerned. */
data class SubtitleTrack(
    val language: String?,
    val forced: Boolean,
    val default: Boolean = false,
    /** For the deaf and hard of hearing: taken only if there is no other. */
    val sdh: Boolean = false,
    val label: String? = null,
)

sealed interface SubtitlePick {
    /** The selection is left as the file and Media3 make it. */
    data object FromFile : SubtitlePick

    /** The track at [index] of the list given to [SubtitleResolver.pick]. */
    data class Show(val index: Int) : SubtitlePick

    /** No full subtitles; Media3 shows the forced track matching the audio, if any, and follows audio changes. */
    data object ForcedOnly : SubtitlePick
}

/** What the profile's subtitle setting shows for a file (docs/SETTINGS_PLAN.md). */
object SubtitleResolver {
    /** [wanted]: the subtitle language; [audio]: the language of the audio track in use, null if unknown. */
    fun pick(mode: SubMode, wanted: String, audio: String?, tracks: List<SubtitleTrack>): SubtitlePick {
        if (mode == SubMode.FILE) return SubtitlePick.FromFile
        val language = LanguageCodes.normalize(wanted)
        val spoken = LanguageCodes.normalize(audio)
        // With audio in an unknown language there is no telling whether it is another one: the file decides.
        if (mode == SubMode.AUTO && spoken == null) return SubtitlePick.FromFile
        val full = mode == SubMode.ALWAYS || mode == SubMode.AUTO && spoken != language
        if (full) fullTrack(language, tracks)?.let { return it }
        // A forced track in the audio language needs no pinning.
        if (forcedTrack(spoken, tracks) != null) return SubtitlePick.ForcedOnly
        return forcedTrack(language, tracks) ?: SubtitlePick.ForcedOnly
    }

    private fun fullTrack(language: String?, tracks: List<SubtitleTrack>): SubtitlePick? {
        if (language == null) return null
        return tracks.indices
            .filter { !tracks[it].forced && LanguageCodes.normalize(tracks[it].language) == language }
            // A track only labelled "forced" (flag missing) comes after the real full ones.
            .minWithOrNull(
                compareBy<Int> { labelledForced(tracks[it]) }.thenBy { tracks[it].sdh }.thenBy { !tracks[it].default },
            )
            ?.let(SubtitlePick::Show)
    }

    private fun forcedTrack(language: String?, tracks: List<SubtitleTrack>): SubtitlePick? {
        if (language == null) return null
        val index = tracks.indexOfFirst { it.forced && LanguageCodes.normalize(it.language) == language }
        return if (index < 0) null else SubtitlePick.Show(index)
    }

    private fun labelledForced(track: SubtitleTrack): Boolean {
        val label = track.label?.lowercase() ?: return false
        return FORCED_LABELS.any { it in label }
    }

    /** "Forced" in the interface languages, as found in track names. */
    private val FORCED_LABELS = listOf("forced", "forzat", "forzad", "forcé", "erzwungen")
}
