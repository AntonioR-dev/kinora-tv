@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import it.homecinema.tv.user.model.TrackSpec
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

/** Item of a controls menu: text and check mark; [value] (e.g. "+0.3 s") is drawn at the end of the row instead of the check mark. */
data class MenuItem(val label: String, val checked: Boolean, val value: String? = null)

/** Translated texts the labels need (from `strings_player.xml`), so [TrackLabels] stays pure. */
data class LabelStrings(
    /** "Unknown language" (language "und" or not recognized). */
    val unknownLanguage: String,
    /** "English (forced)". */
    val forced: (String) -> String,
    /** "Track 2": with no language or label, or to tell two identical items apart. */
    val track: (Int) -> String,
    /** "Mono". */
    val mono: String,
    /** "Stereo". */
    val stereo: String,
)

/** Track labels in the menus: "English", "English · DTS 5.1", "Italian (forced)". */
object TrackLabels {
    /** Bibliographic ISO 639-2 codes that Locale does not know (it uses the terminological ones: "deu", "fra"). */
    private val BIBLIOGRAPHIC = mapOf(
        "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "chi" to "zh", "cze" to "cs",
        "dut" to "nl", "fre" to "fr", "geo" to "ka", "ger" to "de", "gre" to "el", "ice" to "is",
        "mac" to "mk", "mao" to "mi", "may" to "ms", "per" to "fa", "rum" to "ro", "slo" to "sk",
        "tib" to "bo", "wel" to "cy",
    )

    /** From three letters to two ("ita" → "it"); MKV files and saved choices can have the former. */
    private val ISO3_TO_ISO2: Map<String, String> by lazy {
        val map = HashMap<String, String>()
        for (code in Locale.getISOLanguages()) {
            val iso3 = runCatching { Locale.forLanguageTag(code).isO3Language }.getOrNull()
            if (!iso3.isNullOrEmpty()) map[iso3] = code
        }
        map + BIBLIOGRAPHIC
    }

    /** Language name in the default display locale, capitalized ("ita"/"it" → "Italian" in English); null if unknown. */
    fun languageName(code: String?): String? {
        val raw = code?.trim()?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return null
        val tag = Locale.forLanguageTag(raw)
        var lang = tag.language.lowercase(Locale.ROOT)
        if (lang.isEmpty() || lang in UNDETERMINED) return null
        if (lang.length == 3) lang = ISO3_TO_ISO2[lang] ?: return null
        val locale = runCatching { Locale.Builder().setLanguage(lang).setRegion(tag.country).build() }
            .getOrElse { Locale.Builder().setLanguage(lang).build() }
        val display = Locale.getDefault()
        val name = if (locale.country.isNotEmpty()) locale.getDisplayName(display) else locale.getDisplayLanguage(display)
        if (name.isBlank() || name.equals(lang, ignoreCase = true)) return null
        return name.replaceFirstChar { it.titlecase(display) }
    }

    /** Commercial name of the audio format; null if not needed or unknown. */
    fun codecName(mimeType: String?): String? = when (mimeType) {
        MimeTypes.AUDIO_AC3 -> "Dolby Digital"
        MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital Plus"
        MimeTypes.AUDIO_AC4 -> "Dolby AC-4"
        MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
        MimeTypes.AUDIO_DTS -> "DTS"
        MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
        MimeTypes.AUDIO_DTS_EXPRESS -> "DTS Express"
        MimeTypes.AUDIO_DTS_X -> "DTS:X"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_VORBIS -> "Vorbis"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        MimeTypes.AUDIO_RAW -> "PCM"
        else -> null
    }

    /** Channels: 1 Mono, 2 Stereo, 6 "5.1", 8 "7.1"; others are not shown. */
    fun channelsName(channels: Int?, s: LabelStrings): String? = when (channels) {
        1 -> s.mono
        2 -> s.stereo
        6 -> "5.1"
        8 -> "7.1"
        else -> null
    }

    /** The language, or the track label if the language is missing, or "Unknown language". */
    fun name(spec: TrackSpec, s: LabelStrings): String =
        languageName(spec.language) ?: spec.label?.trim()?.takeIf { it.isNotEmpty() } ?: s.unknownLanguage

    /** "English"; with [dupLang] (another track has the same name) also format and channels: "English · DTS 5.1". */
    fun audio(spec: TrackSpec, dupLang: Boolean, s: LabelStrings): String {
        val name = name(spec, s)
        if (!dupLang) return name
        val tech = listOfNotNull(codecName(spec.mimeType), channelsName(spec.channels, s)).joinToString(" ")
        return if (tech.isEmpty()) name else "$name · $tech"
    }

    /** "English", "English (forced)". */
    fun text(spec: TrackSpec, s: LabelStrings): String {
        val name = name(spec, s)
        return if (spec.forced) s.forced(name) else name
    }

    /** Labels of the whole audio menu, all different from one another. */
    fun audioLabels(specs: List<TrackSpec>, s: LabelStrings): List<String> {
        val names = specs.map { name(it, s) }
        val labels = specs.mapIndexed { i, spec -> audio(spec, names.count { it == names[i] } > 1, s) }
        return distinct(labels, specs, s)
    }

    /** Labels of the subtitle tracks (without "None"), all different from one another. */
    fun textLabels(specs: List<TrackSpec>, s: LabelStrings): List<String> = distinct(specs.map { text(it, s) }, specs, s)

    /**
     * Items that are still identical: first the track label is added (if it says something new),
     * then, if that is not enough, "Track N" (N = position in the menu, from 1).
     */
    private fun distinct(labels: List<String>, specs: List<TrackSpec>, s: LabelStrings): List<String> {
        val withLabel = labels.mapIndexed { i, label ->
            val extra = specs[i].label?.trim()?.takeIf { it.isNotEmpty() && !label.contains(it, ignoreCase = true) }
            if (labels.count { it == label } > 1 && extra != null) "$label · $extra" else label
        }
        return withLabel.mapIndexed { i, label ->
            if (withLabel.count { it == label } > 1) "$label · ${s.track(i + 1)}" else label
        }
    }

    private val UNDETERMINED = setOf("und", "mul", "mis", "zxx")
}

/** Track chosen from the menu: [override] to apply, [spec] for the label, [selected] whether it is the one in use. */
data class TrackOption(val override: TrackSelectionOverride, val spec: TrackSpec, val selected: Boolean)

/** Supported audio tracks (the others are not shown). */
internal fun audioOptions(tracks: Tracks): List<TrackOption> = options(tracks, C.TRACK_TYPE_AUDIO)

/** Supported subtitle tracks; in the menu they come after "None". */
internal fun textOptions(tracks: Tracks): List<TrackOption> = options(tracks, C.TRACK_TYPE_TEXT)

private fun options(tracks: Tracks, type: Int): List<TrackOption> =
    tracks.groups.filter { it.type == type }.flatMap { group ->
        (0 until group.length).filter(group::isTrackSupported).map { i ->
            TrackOption(TrackSelectionOverride(group.mediaTrackGroup, i), group.getTrackFormat(i).toTrackSpec(), group.isTrackSelected(i))
        }
    }

// Choice parameters: the same shapes as the Media3 menu (PlayerControlView), which chosenAudio,
// chosenText and applyTrackChoice already read. They are always applied by assigning player.trackSelectionParameters,
// so that onTrackSelectionParametersChanged fires and the choice is saved.

internal fun audioParams(params: TrackSelectionParameters, o: TrackSelectionOverride): TrackSelectionParameters =
    params.buildUpon().setOverrideForType(o).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build()

internal fun textParams(params: TrackSelectionParameters, o: TrackSelectionOverride): TrackSelectionParameters =
    params.buildUpon().setOverrideForType(o).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()

/** "None": no pinned track, non-forced subtitles are ignored (forced ones stay). */
internal fun textOffParams(params: TrackSelectionParameters): TrackSelectionParameters =
    params.buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())
        .build()

internal fun selectAudio(player: Player, o: TrackSelectionOverride) {
    player.trackSelectionParameters = audioParams(player.trackSelectionParameters, o)
}

internal fun selectText(player: Player, o: TrackSelectionOverride) {
    player.trackSelectionParameters = textParams(player.trackSelectionParameters, o)
}

internal fun selectTextOff(player: Player) {
    player.trackSelectionParameters = textOffParams(player.trackSelectionParameters)
}

/** "None" checked: the same rule used to save the choice (subtitles off). */
internal fun textOffChecked(params: TrackSelectionParameters): Boolean = chosenText(params).second

/** Checked item of the audio menu: the track in use; -1 if none. */
internal fun audioCheckedIndex(options: List<TrackOption>): Int = options.indexOfFirst { it.selected }

/** Checked item of the subtitles menu (0 = "None"): off or no track in use → 0. */
internal fun textCheckedIndex(options: List<TrackOption>, params: TrackSelectionParameters): Int {
    if (textOffChecked(params)) return 0
    val selected = options.indexOfFirst { it.selected }
    return if (selected < 0) 0 else selected + 1
}

/** Speed menu: not saved from one playback to the next. */
object SpeedMenu {
    val SPEEDS = listOf(2f, 1.5f, 1.25f, 1f, 0.75f, 0.5f)

    /** "2×", "1.5×", "0.75×"; the decimal separator follows [locale] ("1,5×" in Italian). */
    fun label(f: Float, locale: Locale = Locale.getDefault()): String {
        val separator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
        return BigDecimal(f.toString()).stripTrailingZeros().toPlainString().replace('.', separator) + "×"
    }

    /** Position of [f] in [SPEEDS] (with tolerance); -1 if absent. */
    fun indexOf(f: Float): Int = SPEEDS.indexOfFirst { abs(it - f) < 0.01f }

    /**
     * Speed not applied: a speed other than 1× was requested but the player, after waiting, is back at 1×
     * (with direct AC3 output the audio cannot change speed).
     */
    fun unavailable(requested: Float, actual: Float): Boolean =
        abs(requested - 1f) >= 0.01f && abs(actual - 1f) < 0.01f
}

/** Format menu: Fit, Fill, Stretch. Applied to PlayerView.resizeMode, not saved. */
enum class ZoomMode(val resizeMode: Int) {
    FIT(AspectRatioFrameLayout.RESIZE_MODE_FIT),
    ZOOM(AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FILL(AspectRatioFrameLayout.RESIZE_MODE_FILL),
}
