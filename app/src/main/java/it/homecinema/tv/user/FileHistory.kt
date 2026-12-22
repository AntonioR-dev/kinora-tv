package it.homecinema.tv.user

import it.homecinema.tv.user.model.FileProgress
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.UserState

/** Pure changes of the history of files outside the library. */

/** How many files are remembered, the most recent ones. */
const val MAX_FILES = 200

/** [WatchRules] on the file [key]; over [MAX_FILES] the oldest ones are forgotten, with their track choices. */
internal fun UserState.withFilePosition(key: String, positionMs: Long, durationMs: Long, now: Long): UserState {
    val old = files[key]
    val entry = when (val outcome = WatchRules.onPosition(positionMs, durationMs)) {
        WatchRules.Outcome.Ignore -> return this
        // As in the library, a file watched before stays watched while it is watched again.
        is WatchRules.Outcome.Keep -> FileProgress(outcome.positionMs, durationMs, now, old?.watched == true)
        WatchRules.Outcome.Watched -> FileProgress(0L, durationMs, now, watched = true)
    }
    val all = files + (key to entry)
    if (all.size <= MAX_FILES) return copy(files = all)
    val dropped = all.entries.asSequence()
        .filter { it.key != key }
        .sortedBy { it.value.updatedMs }
        .take(all.size - MAX_FILES)
        .mapTo(HashSet()) { it.key }
    return copy(files = all - dropped, tracks = tracks - dropped)
}

/**
 * The choice of a file can exist before it has a position, so the files' choices have their own limit of [MAX_FILES]:
 * the one changed longest ago goes first (the map keeps the order of insertion, also on disk).
 */
internal fun UserState.withTracks(key: String, choice: TrackChoice): UserState {
    if (!key.startsWith(MediaKeys.FILE_PREFIX)) return copy(tracks = tracks + (key to choice))
    val all = tracks - key + (key to choice)
    val ofFiles = all.keys.filter { it.startsWith(MediaKeys.FILE_PREFIX) }
    return copy(tracks = all - ofFiles.dropLast(MAX_FILES).toSet())
}
