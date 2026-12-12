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

/**
 * Reapplies a saved choice to the tracks of [player] (to be called once the tracks are known).
 * A track the file does not have (e.g. an episode without that language) leaves the default choice.
 * Returns true if it changes the selection in use (only for measurements: a change can reopen the file).
 */
internal fun applyTrackChoice(player: Player, choice: TrackChoice): Boolean {
    val tracks = player.currentTracks
    val builder = player.trackSelectionParameters.buildUpon()
    var reselect = false
    choice.audio?.let { wanted ->
        find(tracks, C.TRACK_TYPE_AUDIO, wanted)?.let {
            builder.setOverrideForType(it)
            if (!it.isSelectedIn(tracks)) reselect = true
        }
    }
    if (choice.textOff) {
        // This changes the selection if a non-forced subtitle is active.
        val active = selectedFormat(tracks, C.TRACK_TYPE_TEXT)
        if (active != null && active.selectionFlags and C.SELECTION_FLAG_FORCED == 0) reselect = true
        // Like "None" in the Media3 menu: only forced subtitles remain.
        builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())
    } else {
        choice.text?.let { wanted ->
            find(tracks, C.TRACK_TYPE_TEXT, wanted)?.let {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(it)
                if (!it.isSelectedIn(tracks)) reselect = true
            }
        }
    }
    player.trackSelectionParameters = builder.build()
    return reselect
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
