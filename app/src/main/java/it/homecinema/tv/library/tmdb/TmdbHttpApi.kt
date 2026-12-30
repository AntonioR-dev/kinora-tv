package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.CastMember
import it.homecinema.tv.library.model.CollectionRef
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.SeasonMeta
import it.homecinema.tv.library.model.ShowMeta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class HttpResult(val code: Int, val body: String, val retryAfterS: Int?)

fun interface HttpTransport {
    suspend fun get(url: HttpUrl, headers: Map<String, String>): HttpResult
}

/**
 * OkHttp transport. Every IOException becomes a [TmdbException.Network] carrying only the class name:
 * the original message (which may contain the URL with the key) is not propagated.
 */
class OkHttpTransport(private val client: OkHttpClient) : HttpTransport {
    override suspend fun get(url: HttpUrl, headers: Map<String, String>): HttpResult {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val call = client.newCall(request)
        return try {
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        cont.resumeWithException(TmdbException.Network(e.javaClass.simpleName.ifEmpty { "IOException" }))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            response.use {
                                cont.resume(
                                    HttpResult(it.code, it.body.string(), it.header("Retry-After")?.trim()?.toIntOrNull()),
                                )
                            }
                        } catch (e: IOException) {
                            cont.resumeWithException(TmdbException.Network(e.javaClass.simpleName.ifEmpty { "IOException" }))
                        }
                    }
                })
            }
        } catch (e: TmdbException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw TmdbException.Network(e.javaClass.simpleName.ifEmpty { "IOException" })
        }
    }
}

/**
 * TMDb client. [language] is the full BCP-47 tag of the metadata (see [MetadataLanguage]). The key never appears in messages, `toString()`, causes or logs
 * (this class writes no logs). [sleeper] (milliseconds) can be injected for tests.
 */
class TmdbHttpApi(
    private val credential: TmdbCredential,
    private val transport: HttpTransport,
    private val limiter: RateLimiter = RateLimiter(20),
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val language: String = MetadataLanguage.LEGACY,
) : TmdbApi {

    /** `include_image_language`: the chosen language, English, no language ("null") and "xx" (no duplicates). */
    private val imageLanguages = listOf(MetadataLanguage.iso639(language), "en", "null", "xx").distinct().joinToString(",")

    override suspend fun searchMovies(query: String, year: Int?): List<TmdbCandidate> {
        val url = urlOf("search/movie") {
            addQueryParameter("query", query)
            if (year != null) addQueryParameter("year", year.toString())
            addQueryParameter("language", language)
            addQueryParameter("include_adult", "false")
        }
        return decode<SearchResponseDto>(fetch(url)).results.map { it.toCandidate(show = false) }
    }

    override suspend fun searchShows(query: String, year: Int?): List<TmdbCandidate> {
        val url = urlOf("search/tv") {
            addQueryParameter("query", query)
            if (year != null) addQueryParameter("first_air_date_year", year.toString())
            addQueryParameter("language", language)
            addQueryParameter("include_adult", "false")
        }
        return decode<SearchResponseDto>(fetch(url)).results.map { it.toCandidate(show = true) }
    }

    override suspend fun movie(id: Int, nowMs: Long): MovieMeta {
        val url = urlOf("movie/$id") {
            addQueryParameter("language", language)
            addQueryParameter("append_to_response", MOVIE_APPENDS.joinToString(","))
            addQueryParameter("include_image_language", imageLanguages)
        }
        val d = decode<MovieDto>(fetch(url))
        return MovieMeta(
            tmdbId = d.id,
            title = d.title.orEmpty(),
            originalTitle = d.originalTitle.blankToNull(),
            overview = overviewWithFallback(d.overview, d.translations),
            releaseDate = d.releaseDate.blankToNull(),
            runtimeMin = d.runtime?.takeIf { it > 0 },
            genres = d.genres.mapNotNull { it.name.blankToNull() },
            posterPath = d.posterPath.blankToNull(),
            backdropPath = d.backdropPath.blankToNull(),
            cast = castOf(d.credits),
            voteAverage = d.voteAverage?.takeIf { it > 0.0 },
            fetchedMs = nowMs,
            logoPath = logoOf(d.images),
            textlessBackdropPath = textlessOf(d.backdropPath, d.images),
            textlessPosterPath = textlessPosterOf(d.images),
            certification = Certifications.movie(
                d.releaseDates?.results.orEmpty()
                    .mapNotNull { r -> r.country.blankToNull()?.let { it.uppercase() to r } }
                    .groupBy({ it.first }, { it.second })
                    .mapValues { (_, rs) -> rs.flatMap { r -> r.releaseDates.map { it.certification.orEmpty() to it.type } } },
                language,
            ),
            collection = d.belongsToCollection?.takeIf { it.id > 0 }?.let {
                CollectionRef(it.id, it.name?.trim().orEmpty(), it.posterPath.blankToNull(), it.backdropPath.blankToNull())
            },
            metaSchema = MetaSchema.CURRENT,
            metaLanguage = language,
            originalLanguage = originalLanguageOf(d.originalLanguage),
        )
    }

    override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails {
        val wanted = seasons.filter { it >= 0 }.sorted()
        // The cap of 20 appends per call includes the 4 fixed ones: 16 seasons in the first call.
        val firstBatch = wanted.take(MAX_APPENDS - SHOW_APPENDS.size)
        val rest = wanted.drop(firstBatch.size).chunked(MAX_APPENDS)

        val root = fetchObject(
            urlOf("tv/$id") {
                addQueryParameter("language", language)
                addQueryParameter(
                    "append_to_response",
                    (SHOW_APPENDS + firstBatch.map { "season/$it" }).joinToString(","),
                )
                addQueryParameter("include_image_language", imageLanguages)
            },
        )
        val d = json.decodeFromJsonElement(ShowDto.serializer(), root)

        val seasonObjects = HashMap<Int, JsonObject>()
        firstBatch.forEach { n -> (root["season/$n"] as? JsonObject)?.let { seasonObjects[n] = it } }
        for (batch in rest) {
            val extra = fetchObject(
                urlOf("tv/$id") {
                    addQueryParameter("language", language)
                    addQueryParameter("append_to_response", batch.joinToString(",") { "season/$it" })
                },
            )
            batch.forEach { n -> (extra["season/$n"] as? JsonObject)?.let { seasonObjects[n] = it } }
        }
        // Fallback: season requested but not returned by the append -> dedicated call.
        for (n in wanted) {
            if (n in seasonObjects) continue
            try {
                seasonObjects[n] = fetchObject(urlOf("tv/$id/season/$n") { addQueryParameter("language", language) })
            } catch (_: TmdbException.NotFound) {
                // season missing on TMDb: no episodes
            }
        }

        val episodes = wanted.flatMap { n ->
            val s = seasonObjects[n] ?: return@flatMap emptyList()
            json.decodeFromJsonElement(SeasonDetailDto.serializer(), s).episodes.map { e ->
                EpisodeMeta(
                    season = e.seasonNumber ?: n,
                    episode = e.episodeNumber,
                    title = e.name.blankToNull(),
                    overview = e.overview.blankToNull(),
                    stillPath = e.stillPath.blankToNull(),
                    airDate = e.airDate.blankToNull(),
                    runtimeMin = e.runtime?.takeIf { it > 0 },
                )
            }
        }
        val meta = ShowMeta(
            tmdbId = d.id,
            title = d.name.orEmpty(),
            originalTitle = d.originalName.blankToNull(),
            overview = overviewWithFallback(d.overview, d.translations),
            firstAirYear = yearOf(d.firstAirDate),
            genres = d.genres.mapNotNull { it.name.blankToNull() },
            posterPath = d.posterPath.blankToNull(),
            backdropPath = d.backdropPath.blankToNull(),
            cast = castOf(d.credits),
            seasons = d.seasons.map {
                SeasonMeta(it.seasonNumber, it.name.blankToNull(), it.overview.blankToNull(), it.posterPath.blankToNull(), it.episodeCount)
            },
            fetchedMs = nowMs,
            logoPath = logoOf(d.images),
            textlessBackdropPath = textlessOf(d.backdropPath, d.images),
            textlessPosterPath = textlessPosterOf(d.images),
            certification = Certifications.show(
                d.contentRatings?.results.orEmpty()
                    .mapNotNull { r -> r.country.blankToNull()?.let { c -> r.rating.blankToNull()?.let { c.uppercase() to it } } }
                    .toMap(),
                language,
            ),
            voteAverage = d.voteAverage?.takeIf { it > 0.0 },
            numberOfSeasons = d.numberOfSeasons?.takeIf { it >= 0 },
            metaSchema = MetaSchema.CURRENT,
            metaLanguage = language,
            originalLanguage = originalLanguageOf(d.originalLanguage),
        )
        return ShowDetails(meta, episodes)
    }

    // ---- network -------------------------------------------------------------------------------

    private fun urlOf(path: String, params: HttpUrl.Builder.() -> Unit): HttpUrl =
        BASE.toHttpUrl().newBuilder().addPathSegments(path).apply(params).build()

    private suspend fun fetchObject(url: HttpUrl): JsonObject =
        decode<JsonObject>(fetch(url))

    /**
     * One lightweight authenticated call (GET `configuration`), no retries: used to check a key.
     * Throws [TmdbException]: [TmdbException.Unauthorized] when TMDb rejects the key.
     */
    suspend fun ping() {
        val res = fetchOnce(urlOf("configuration") {})
        when (res.code) {
            in 200..299 -> decode<JsonObject>(res.body)
            401 -> throw TmdbException.Unauthorized()
            404 -> throw TmdbException.NotFound()
            429 -> throw TmdbException.RateLimited((res.retryAfterS ?: DEFAULT_RETRY_AFTER_S).coerceIn(0, MAX_RETRY_AFTER_S))
            else -> throw TmdbException.Server(res.code)
        }
    }

    /** Runs the GET with the rate limiter and retries (429: Retry-After, max 2; 5xx: one retry after 1 s). */
    private suspend fun fetch(url: HttpUrl): String {
        var rateRetries = 0
        var serverRetries = 0
        while (true) {
            val res = fetchOnce(url)
            when (res.code) {
                in 200..299 -> return res.body
                401 -> throw TmdbException.Unauthorized()
                404 -> throw TmdbException.NotFound()
                429 -> {
                    val waitS = (res.retryAfterS ?: DEFAULT_RETRY_AFTER_S).coerceIn(0, MAX_RETRY_AFTER_S)
                    if (rateRetries >= MAX_RATE_RETRIES) throw TmdbException.RateLimited(waitS)
                    rateRetries++
                    sleeper(waitS * 1000L)
                }
                in 500..599 -> {
                    if (serverRetries >= 1) throw TmdbException.Server(res.code)
                    serverRetries++
                    sleeper(SERVER_RETRY_MS)
                }
                else -> throw TmdbException.Server(res.code)
            }
        }
    }

    /** A single rate-limited, authenticated GET; transport failures become [TmdbException.Network]. */
    private suspend fun fetchOnce(url: HttpUrl): HttpResult {
        val authUrl = credential.applyTo(url)
        val headers = credential.headers() + ("Accept" to "application/json")
        limiter.acquire()
        return try {
            transport.get(authUrl, headers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TmdbException) {
            throw e
        } catch (e: Exception) {
            // Never propagate the message or cause: they could contain the URL with the key.
            throw TmdbException.Network(e.javaClass.simpleName.ifEmpty { "Exception" })
        }
    }

    private inline fun <reified T> decode(body: String): T =
        try {
            json.decodeFromString<T>(body)
        } catch (e: Exception) {
            // The serialization message may quote fragments of the body: only the class name is kept.
            throw TmdbException.Network(e.javaClass.simpleName.ifEmpty { "Exception" })
        }

    // ---- conversions -----------------------------------------------------------------------

    private fun SearchResultDto.toCandidate(show: Boolean) = TmdbCandidate(
        id = id,
        title = (if (show) name else title) ?: title ?: name ?: "",
        originalTitle = (if (show) originalName else originalTitle) ?: originalTitle ?: originalName ?: "",
        year = yearOf(if (show) firstAirDate else releaseDate),
        popularity = popularity,
        originCountries = originCountry,
        overview = overview.blankToNull(),
        posterPath = posterPath.blankToNull(),
    )

    /** TMDb answers "xx" for titles with no language. */
    private fun originalLanguageOf(code: String?): String? = code.blankToNull()?.takeUnless { it == "xx" }

    private fun logoOf(images: ImagesDto?): String? =
        LogoPicker.pick(
            images?.logos.orEmpty().mapNotNull { l ->
                val path = l.filePath.blankToNull() ?: return@mapNotNull null
                LogoCandidate(path, l.language, l.voteAverage, l.voteCount, l.width, l.aspectRatio)
            },
            language,
        )

    /** Text-free backdrop from `images.backdrops` (see [BackdropPicker]); null if none is suitable. */
    private fun textlessOf(primary: String?, images: ImagesDto?): String? =
        BackdropPicker.pick(
            primary,
            images?.backdrops.orEmpty().mapNotNull { b ->
                val path = b.filePath.blankToNull() ?: return@mapNotNull null
                BackdropCandidate(path, b.language, b.voteAverage, b.voteCount, b.width, b.aspectRatio)
            },
        )

    /** Text-free poster from `images.posters` (see [PosterPicker]); null if none is suitable. */
    private fun textlessPosterOf(images: ImagesDto?): String? =
        PosterPicker.pick(
            images?.posters.orEmpty().mapNotNull { p ->
                val path = p.filePath.blankToNull() ?: return@mapNotNull null
                PosterCandidate(path, p.language, p.voteAverage, p.voteCount, p.width, p.aspectRatio)
            },
        )

    private fun castOf(credits: CreditsDto?): List<CastMember> =
        credits?.cast.orEmpty()
            .sortedBy { it.order }
            .mapNotNull { c ->
                val name = c.name.blankToNull() ?: return@mapNotNull null
                CastMember(name, c.character.blankToNull(), c.profilePath.blankToNull())
            }
            .take(MAX_CAST)

    /** Overview in the chosen language; if empty, the English one from the translations; otherwise null. */
    private fun overviewWithFallback(chosen: String?, translations: TranslationsDto?): String? =
        chosen.blankToNull() ?: translations?.translations.orEmpty()
            .firstOrNull { t -> t.language == "en" && !t.data?.overview.isNullOrBlank() }
            ?.data?.overview.blankToNull()

    private fun yearOf(date: String?): Int? = date?.take(4)?.toIntOrNull()

    private fun String?.blankToNull(): String? = this?.takeIf { it.isNotBlank() }

    private companion object {
        const val BASE = "https://api.themoviedb.org/3/"
        const val MAX_APPENDS = 20
        val MOVIE_APPENDS = listOf("credits", "translations", "images", "release_dates")
        val SHOW_APPENDS = listOf("credits", "translations", "images", "content_ratings")
        // `include_image_language` is required: without it, `images` returns only the images in the request
        // language. "xx" is the TMDb code for "no language": the text-free backdrops are needed (BackdropPicker).
        const val MAX_CAST = 15
        const val MAX_RATE_RETRIES = 2
        const val DEFAULT_RETRY_AFTER_S = 2
        const val MAX_RETRY_AFTER_S = 30
        const val SERVER_RETRY_MS = 1_000L
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }
    }
}
