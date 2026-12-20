@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import it.homecinema.tv.ui.settings.SubMode
import it.homecinema.tv.ui.settings.TrackSettings
import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.TrackSpec

/** Savable description of the track. */
internal fun Format.toTrackSpec(): TrackSpec = TrackSpec(
    language = language,
    label = label,
    channels = channelCount.takeIf { it != Format.NO_VALUE },
    mimeType = sampleMimeType,
    forced = selectionFlags and C.SELECTION_FLAG_FORCED != 0,
)

/** Types (audio, subtitles) whose choice differs between [old] and [new]. */
internal fun changedTrackTypes(old: TrackSelectionParameters, new: TrackSelectionParameters): Set<Int> =
    setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT).filterTo(HashSet()) { old.choiceOf(it) != new.choiceOf(it) }

/**
 * Audio chosen by the user: the pinned track, null if automatic. It is read from the parameters and not from
 * the tracks in use: choosing the already active track does not change the selection, but it is still a choice.
 */
internal fun chosenAudio(params: TrackSelectionParameters): TrackSpec? = params.overrideFormat(C.TRACK_TYPE_AUDIO)?.toTrackSpec()

/**
 * Subtitles chosen by the user: (pinned track, off). The Media3 menu's "None" removes the
 * pinned track and ignores non-forced subtitles (forced ones stay): it counts as off.
 */
internal fun chosenText(params: TrackSelectionParameters): Pair<TrackSpec?, Boolean> = when {
    params.overrideFormat(C.TRACK_TYPE_TEXT) != null && C.TRACK_TYPE_TEXT !in params.disabledTrackTypes ->
        params.overrideFormat(C.TRACK_TYPE_TEXT)?.toTrackSpec() to false
    C.TRACK_TYPE_TEXT in params.disabledTrackTypes ||
        params.ignoredTextSelectionFlags and C.SELECTION_FLAG_FORCED.inv() != 0 -> null to true
    else -> null to false
}

/** Format of the track pinned for [type] (the first one, if the group pins more than one). */
private fun TrackSelectionParameters.overrideFormat(type: Int): Format? =
    overrides.values.firstOrNull { it.type == type && it.trackIndices.isNotEmpty() }
        ?.let { it.mediaTrackGroup.getFormat(it.trackIndices[0]) }

private fun TrackSelectionParameters.choiceOf(type: Int): Any = listOf(
    overrides.values.filter { it.type == type }.toSet(),
    type in disabledTrackTypes,
    if (type == C.TRACK_TYPE_TEXT) ignoredTextSelectionFlags else 0,
)

/** What the profile asks for on a file: its [settings] and the subtitle language in effect. */
internal data class TrackPreference(val settings: TrackSettings, val subtitleLanguage: String)

/**
 * The parameters to set before the file is prepared: the preferred audio language ([original] = the title's
 * original one, null if unknown) and, for "forced only", no full subtitles. With the default settings [params]
 * are returned as they are. A track pinned later wins over both.
 */
internal fun preferenceParams(
    params: TrackSelectionParameters,
    settings: TrackSettings,
    original: String?,
): TrackSelectionParameters {
    val audio = settings.audioLanguage(original)
    if (audio == null && settings.subMode != SubMode.FORCED) return params
    val builder = params.buildUpon()
    if (audio != null) builder.setPreferredAudioLanguage(audio)
    if (settings.subMode == SubMode.FORCED) builder.forcedOnly()
    return builder.build()
}

/** Like "None" in the Media3 menu, and with no preference that would bring full subtitles back. */
private fun TrackSelectionParameters.Builder.forcedOnly(): TrackSelectionParameters.Builder =
    clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .setPreferredTextLanguages()
        // System captions may ask for caption tracks by role: they are full subtitles too.
        .setPreferredTextRoleFlags(0)
        .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())

/**
 * Applies to the tracks of [player] (to be called once they are known) the saved [choice] and, for what it does not
 * decide, the profile's [preference]: saved choice, then profile, then file; audio and subtitles on their own.
 * A saved track the file does not have (e.g. an episode without that language) counts as not decided.
 * Returns true if it changes the selection in use (only for measurements: a change can reopen the file).
 */
internal fun applyTracks(player: Player, choice: TrackChoice?, preference: TrackPreference): Boolean {
    val tracks = player.currentTracks
    val builder = player.trackSelectionParameters.buildUpon()
    var changed = false
    var reselect = false
    var pinnedAudio: Format? = null
    choice?.audio?.let { wanted ->
        find(tracks, C.TRACK_TYPE_AUDIO, wanted)?.let {
            builder.setOverrideForType(it)
            changed = true
            pinnedAudio = it.mediaTrackGroup.getFormat(it.trackIndices[0])
            if (!it.isSelectedIn(tracks)) reselect = true
        }
    }
    val savedText = choice?.text?.let { find(tracks, C.TRACK_TYPE_TEXT, it) }
    when {
        choice?.textOff == true -> {
            // This changes the selection if a non-forced subtitle is active.
            if (hasFullSubtitles(tracks)) reselect = true
            // Like "None" in the Media3 menu: only forced subtitles remain.
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())
            changed = true
        }
        savedText != null -> {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(savedText)
            changed = true
            if (!savedText.isSelectedIn(tracks)) reselect = true
        }
        else -> {
            val options = textOptions(tracks)
            // The audio in use once the parameters above have taken effect.
            val audio = (pinnedAudio ?: selectedFormat(tracks, C.TRACK_TYPE_AUDIO))?.language
            val pick = pickSubtitles(options, audio, preference)
            when (pick) {
                SubtitlePick.FromFile -> Unit
                is SubtitlePick.Show -> {
                    val override = options[pick.index].override
                    builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(override)
                    changed = true
                    if (!override.isSelectedIn(tracks)) reselect = true
                }
                SubtitlePick.ForcedOnly -> {
                    builder.forcedOnly()
                    changed = true
                    if (hasFullSubtitles(tracks)) reselect = true
                }
            }
        }
    }
    if (changed) player.trackSelectionParameters = builder.build()
    return reselect
}

private fun pickSubtitles(options: List<TrackOption>, audio: String?, preference: TrackPreference): SubtitlePick =
    SubtitleResolver.pick(
        preference.settings.subMode,
        preference.subtitleLanguage,
        audio,
        options.map { subtitleTrack(it.override.mediaTrackGroup.getFormat(it.override.trackIndices[0])) },
    )

/** Whether the profile still decides the subtitles of the title: the user has not chosen any. */
internal fun followsAudio(choice: TrackChoice?): Boolean = choice?.text == null && choice?.textOff != true

/**
 * [params] with the profile's subtitles worked out again for a new [audio] language; null if the profile leaves
 * them to the file. [fileParams]: the parameters before any preference, to go back to the file's own selection.
 */
internal fun subtitlesForAudio(
    params: TrackSelectionParameters,
    fileParams: TrackSelectionParameters,
    tracks: Tracks,
    audio: String?,
    preference: TrackPreference,
): TrackSelectionParameters? {
    if (preference.settings.subMode == SubMode.FILE) return null
    val options = textOptions(tracks)
    val builder = params.buildUpon()
    when (val pick = pickSubtitles(options, audio, preference)) {
        SubtitlePick.FromFile -> builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setPreferredTextLanguages(*fileParams.preferredTextLanguages.toTypedArray())
            .setPreferredTextRoleFlags(fileParams.preferredTextRoleFlags)
            .setIgnoredTextSelectionFlags(fileParams.ignoredTextSelectionFlags)
        is SubtitlePick.Show -> builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(options[pick.index].override)
        SubtitlePick.ForcedOnly -> builder.forcedOnly()
    }
    return builder.build()
}

/** [previous] updated with the menu pick of [type] now in [params]. */
internal fun pickedChoice(previous: TrackChoice?, type: Int, params: TrackSelectionParameters): TrackChoice =
    if (type == C.TRACK_TYPE_AUDIO) {
        TrackChoices.withAudio(previous, chosenAudio(params))
    } else {
        val (text, off) = chosenText(params)
        TrackChoices.withText(previous, text, off)
    }

private fun subtitleTrack(format: Format) = SubtitleTrack(
    language = format.language,
    forced = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0,
    default = format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0,
    sdh = format.roleFlags and (C.ROLE_FLAG_CAPTION or C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0 ||
        format.label?.contains("SDH", ignoreCase = true) == true,
    label = format.label,
)

private fun hasFullSubtitles(tracks: Tracks): Boolean {
    val active = selectedFormat(tracks, C.TRACK_TYPE_TEXT) ?: return false
    return active.selectionFlags and C.SELECTION_FLAG_FORCED == 0
}

private fun TrackSelectionOverride.isSelectedIn(tracks: Tracks): Boolean =
    tracks.groups.any { group ->
        group.mediaTrackGroup == mediaTrackGroup && trackIndices.all { group.isTrackSelected(it) }
    }

private fun selectedFormat(tracks: Tracks, type: Int): Format? {
    for (group in tracks.groups) {
        if (group.type != type) continue
        for (i in 0 until group.length) {
            if (group.isTrackSelected(i)) return group.getTrackFormat(i)
        }
    }
    return null
}

private fun find(tracks: Tracks, type: Int, wanted: TrackSpec): TrackSelectionOverride? {
    val options = tracks.groups
        .filter { it.type == type }
        .flatMap { group -> (0 until group.length).filter(group::isTrackSupported).map { group to it } }
    val index = TrackMatcher.best(wanted, options.map { (group, i) -> group.getTrackFormat(i).toTrackSpec() })
        ?: return null
    val (group, track) = options[index]
    return TrackSelectionOverride(group.mediaTrackGroup, track)
}
