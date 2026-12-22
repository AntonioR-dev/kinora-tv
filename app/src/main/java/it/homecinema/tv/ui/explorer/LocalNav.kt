package it.homecinema.tv.ui.explorer

import it.homecinema.tv.data.smb.ExplorerSort
import it.homecinema.tv.data.smb.FolderCap
import it.homecinema.tv.data.smb.ListingSummary
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.ui.settings.UseFolderAction
import it.homecinema.tv.user.UserStateIndex
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState

/** Pure logic of the local explorer (tested on the JVM). */

/**
 * Where the local explorer is: the list of volumes ([volume] null) or a folder of one of them ([volume] is its key,
 * [path] is relative to its root with "/", empty = the root).
 */
data class LocalNav(val volume: String? = null, val path: String = "") {
    /** Where we are after [up], and the child we came from (to give it focus again). */
    data class Up(val nav: LocalNav, val previousChild: String?)

    val isVolumeList: Boolean get() = volume == null

    val segments: List<String> get() = path.split('/').filter { it.isNotEmpty() }

    fun enter(name: String): LocalNav =
        if (volume == null) LocalNav(name, "") else copy(path = (segments + name).joinToString("/"))

    /** One level up; at the list of volumes there is nowhere to go. */
    fun up(): Up = when {
        volume == null -> Up(this, null)
        segments.isEmpty() -> Up(LocalNav(), volume)
        else -> Up(copy(path = segments.dropLast(1).joinToString("/")), segments.last())
    }
}

/**
 * The volume to focus after the list changed from [before] to [after]: the [focused] one if it is still there, else
 * the one that took its place.
 */
fun volumeFocus(before: List<String>, after: List<String>, focused: String?): String? {
    if (focused == null || focused in after) return focused
    val index = before.indexOf(focused)
    return if (index < 0) null else after.getOrNull(minOf(index, after.lastIndex))
}

/** [entries] is what is shown (possibly capped); [summary] counts the whole folder. */
class LocalListing(val entries: List<RemoteEntry>, val capped: Boolean, val summary: ListingSummary)

/** Folders first, then videos, each in natural order; at most [FolderCap.MAX] rows. */
fun localListing(entries: List<RemoteEntry>): LocalListing {
    val sorted = entries.sortedWith { a, b ->
        if (a.isFolder != b.isFolder) {
            if (a.isFolder) -1 else 1
        } else {
            ExplorerSort.compare(a.name, b.name)
        }
    }
    val folders = sorted.count { it.isFolder }
    return LocalListing(
        entries = FolderCap.apply(sorted),
        capped = FolderCap.isCapped(sorted.size),
        summary = ListingSummary(folders, sorted.size - folders),
    )
}

/**
 * What OK on the top button does. [candidate] is what would be saved; null when nothing can be (a volume that cannot
 * be recognised again). Another [current] source of any type is replaced only after asking.
 */
fun useLocalFolderAction(current: LibrarySource?, candidate: LocalSource?): UseFolderAction = when {
    candidate == null -> UseFolderAction.NONE
    current == null -> UseFolderAction.SAVE
    current.id == candidate.id -> UseFolderAction.NONE
    else -> UseFolderAction.CONFIRM_REPLACE
}

/** The title of the library a file belongs to. */
sealed interface LibraryHit {
    data class Movie(val key: String) : LibraryHit
    data class Episode(val showKey: String, val mediaKey: String) : LibraryHit
}

/**
 * The title of [library] whose file is [path]; null if the file is not in it, or if the library is not the one of
 * the source [sourceId].
 */
fun libraryHit(library: Library?, sourceId: String, path: String): LibraryHit? {
    if (library == null || library.sourceId != sourceId) return null
    library.movies.firstOrNull { movie -> movie.files.any { it.path == path } }
        ?.let { return LibraryHit.Movie(it.key) }
    for (show in library.shows) {
        val ep = show.episodes.firstOrNull { it.file.path == path } ?: continue
        return LibraryHit.Episode(show.key, MediaKeys.episode(show.key, ep.season, ep.episode, ep.file.path))
    }
    return null
}

/** The history entry of every file of [library], by path. */
fun libraryRefs(library: Library?): Map<String, MediaRef> = buildMap {
    library?.movies?.forEach { movie ->
        val ref = MediaRef(MediaKeys.movie(movie.key), movie.key, UserMediaType.MOVIE, movie.meta?.tmdbId)
        movie.files.forEach { put(it.path, ref) }
    }
    library?.shows?.forEach { show ->
        show.episodes.forEach { ep ->
            val key = MediaKeys.episode(show.key, ep.season, ep.episode, ep.file.path)
            put(
                ep.file.path,
                MediaRef(key, show.key, UserMediaType.EPISODE, show.meta?.tmdbId, ep.season, ep.episode),
            )
        }
    }
}

/** What a row of the explorer says about a video, and what OK on it asks. [positionMs] 0 = nothing to resume. */
data class FileStatus(val positionMs: Long = 0L, val durationMs: Long = 0L, val watched: Boolean = false)

/**
 * From the library history ([index], built on [user]) if the file is a title ([ref]), else from the history of files
 * ([fileKey]).
 */
fun fileStatus(user: UserState, index: UserStateIndex, ref: MediaRef?, fileKey: String?): FileStatus {
    if (ref != null) {
        val progress = index.progress(ref)
        return FileStatus(progress?.positionMs ?: 0L, progress?.durationMs ?: 0L, index.isWatched(ref))
    }
    val file = fileKey?.let { user.files[it] } ?: return FileStatus()
    return FileStatus(file.positionMs, file.durationMs, file.watched)
}
