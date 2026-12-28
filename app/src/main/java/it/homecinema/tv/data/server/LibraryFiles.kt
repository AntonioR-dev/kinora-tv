package it.homecinema.tv.data.server

import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef

/** Every file of the movies and episodes [refs] name: every version of each, not only the one shown. */
fun versionsOf(library: Library, refs: List<MediaRef>): List<FileRef> {
    val wanted = refs.mapTo(HashSet()) { it.mediaKey }
    val movies = library.movies.filter { MediaKeys.movie(it.key) in wanted }.flatMap { it.files }
    val episodes = library.shows.flatMap { show ->
        show.episodes.filter { MediaKeys.episode(show.key, it.season, it.episode, it.file.path) in wanted }
            .map { it.file }
    }
    return movies + episodes
}
