package it.homecinema.tv.library

import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.library.model.RecognizedEpisode
import java.util.Locale

/** An HD and a 4K library hold the same title twice: one title with several versions, ordered as for files. */
fun mergeServerMovies(list: List<Recognized.Movie>): List<Recognized.Movie> =
    list.groupBy { it.key }.values.map { same ->
        val first = same.first()
        first.copy(
            year = same.firstNotNullOfOrNull { it.year },
            altTitles = same.flatMap { listOf(it.title) + it.altTitles }.filter { it != first.title }.distinct(),
            files = same.flatMap { it.files }.distinctBy { it.path }.sortedBy { it.name.lowercase(Locale.ROOT) },
        )
    }

/** As [mergeServerMovies], for series. */
fun mergeServerShows(list: List<Recognized.Show>): List<Recognized.Show> =
    list.groupBy { it.key }.values.map { same ->
        val first = same.first()
        first.copy(
            year = same.firstNotNullOfOrNull { it.year },
            altTitles = same.flatMap { listOf(it.title) + it.altTitles }.filter { it != first.title }.distinct(),
            episodes = same.flatMap { it.episodes }.distinctBy { it.file.path }.sortedWith(
                compareBy<RecognizedEpisode>(
                    { it.season }, { it.episode ?: Int.MAX_VALUE }, { it.file.name.lowercase(Locale.ROOT) },
                ),
            ),
        )
    }
