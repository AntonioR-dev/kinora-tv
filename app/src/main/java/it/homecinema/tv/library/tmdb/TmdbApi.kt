package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowMeta
import java.io.IOException

data class TmdbCandidate(
    val id: Int,
    val title: String,
    val originalTitle: String,
    val year: Int?,
    val popularity: Double,
    val originCountries: List<String> = emptyList(),
    val overview: String? = null,
    val posterPath: String? = null,
)

/** Only the requested seasons. */
data class ShowDetails(val meta: ShowMeta, val episodes: List<EpisodeMeta>)

/** The metadata language is chosen when the implementation is created (see [TmdbHttpApi]), not per call. */
interface TmdbApi {
    suspend fun searchMovies(query: String, year: Int?): List<TmdbCandidate>
    suspend fun searchShows(query: String, year: Int?): List<TmdbCandidate>
    suspend fun movie(id: Int, nowMs: Long): MovieMeta
    suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails
}

sealed class TmdbException(message: String) : IOException(message) {
    class Unauthorized : TmdbException("tmdb 401")
    class NotFound : TmdbException("tmdb 404")
    class RateLimited(val retryAfterS: Int) : TmdbException("tmdb 429")
    class Server(val code: Int) : TmdbException("tmdb $code")
    class Network(kind: String) : TmdbException("tmdb network $kind") // kind = class name, never the URL
}
