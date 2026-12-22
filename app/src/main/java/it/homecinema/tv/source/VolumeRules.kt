package it.homecinema.tv.source

import it.homecinema.tv.data.local.VolumeChange
import it.homecinema.tv.library.model.ScanStatus

/** What a mounted or removed volume means for the app. Pure logic, tested on the JVM. */

/**
 * Whether [change] calls for a refresh (restarting the one that runs) of the [active] source. On mount: always. On
 * removal: unless [status] already says that the drive is missing; the refresh then stops the walk, keeps the saved
 * library and reports why it could not be updated.
 */
fun refreshesLibrary(change: VolumeChange, active: LibrarySource?, status: ScanStatus): Boolean {
    if (active !is LocalSource || !change.matches(active.volumeId)) return false
    if (change.kind == VolumeChange.Kind.MOUNTED) return true
    return (status as? ScanStatus.Offline)?.kind != SourceProblem.Kind.DRIVE_MISSING
}

/** Whether what is read from the volume [volumeKey] has to be closed. */
fun removes(change: VolumeChange, volumeKey: String): Boolean =
    change.kind == VolumeChange.Kind.GONE && change.matches(volumeKey)

/** [mountedKeys] null = the volumes could not be read: playing is then tried, and the player says what is wrong. */
fun driveMissing(source: LocalSource, mountedKeys: List<String>?): Boolean =
    mountedKeys != null && source.volumeId !in mountedKeys
