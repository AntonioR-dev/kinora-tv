package it.homecinema.tv.segments

import it.homecinema.tv.library.tmdb.HttpTransport
import java.io.IOException
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Looks up intro/recap ranges on TheIntroDB. Only the show's TMDb id, season and episode go out: no
 * duration, no auth header. Nothing here logs, and the URL or ids never appear in any message.
 *
 * Failures (429, 5xx, network, other statuses) return an empty list and are NOT cached, so the next
 * play tries again; a clean 404/400 or a decodable answer without segments is cached as a negative result. An undecodable
 * 200 body (HTML, schema change) is not cached.
 */
class TheIntroDbClient(
    private val transport: HttpTransport,
    private val cache: SegmentCache,
    private val clock: () -> Long,
) {
    suspend fun clearCache() = cache.clear()

    suspend fun lookup(q: SegmentQuery): List<SkipRange> {
        val key = "tv:${q.tmdbId}:${q.season}:${q.episode}"
        cache.get(key, clock())?.let { return it.ranges }
        val url = BASE.toHttpUrl().newBuilder()
            .addQueryParameter("tmdb_id", q.tmdbId.toString())
            .addQueryParameter("season", q.season.toString())
            .addQueryParameter("episode", q.episode.toString())
            .build()
        val result = try {
            transport.get(url, emptyMap())
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            return emptyList()
        } catch (_: RuntimeException) {
            return emptyList()
        }
        return when (result.code) {
            200 -> TheIntroDbParser.parse(result.body)?.also { cache.put(key, it, clock()) } ?: emptyList()
            404, 400 -> emptyList<SkipRange>().also { cache.put(key, it, clock()) }
            else -> emptyList()
        }
    }

    private companion object {
        const val BASE = "https://api.theintrodb.org/v4/media"
    }
}
