package it.homecinema.tv.library.tmdb

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal class SearchResponseDto(val results: List<SearchResultDto> = emptyList())

@Serializable
internal class SearchResultDto(
    val id: Int,
    val title: String? = null,
    val name: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    val popularity: Double = 0.0,
    @SerialName("origin_country") val originCountry: List<String> = emptyList(),
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
)

@Serializable
internal class GenreDto(val name: String? = null)

@Serializable
internal class CastDto(
    val name: String? = null,
    val character: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
    val order: Int = Int.MAX_VALUE,
)

@Serializable
internal class CreditsDto(val cast: List<CastDto> = emptyList())

@Serializable
internal class TranslationDataDto(val overview: String? = null)

@Serializable
internal class TranslationDto(
    @SerialName("iso_639_1") val language: String? = null,
    val data: TranslationDataDto? = null,
)

@Serializable
internal class TranslationsDto(val translations: List<TranslationDto> = emptyList())

@Serializable
internal class MovieDto(
    val id: Int,
    val title: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    @SerialName("original_language") val originalLanguage: String? = null,
    val overview: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    val runtime: Int? = null,
    val genres: List<GenreDto> = emptyList(),
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    val credits: CreditsDto? = null,
    val translations: TranslationsDto? = null,
    val images: ImagesDto? = null,
    @SerialName("release_dates") val releaseDates: ReleaseDatesDto? = null,
    @SerialName("belongs_to_collection") val belongsToCollection: CollectionDto? = null,
)

@Serializable
internal class SeasonSummaryDto(
    @SerialName("season_number") val seasonNumber: Int,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("episode_count") val episodeCount: Int? = null,
)

@Serializable
internal class ShowDto(
    val id: Int,
    val name: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("original_language") val originalLanguage: String? = null,
    val overview: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    val genres: List<GenreDto> = emptyList(),
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    val credits: CreditsDto? = null,
    val translations: TranslationsDto? = null,
    val seasons: List<SeasonSummaryDto> = emptyList(),
    val images: ImagesDto? = null,
    @SerialName("content_ratings") val contentRatings: ContentRatingsDto? = null,
    @SerialName("number_of_seasons") val numberOfSeasons: Int? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
)

@Serializable
internal class EpisodeDto(
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("still_path") val stillPath: String? = null,
    @SerialName("air_date") val airDate: String? = null,
    val runtime: Int? = null,
)

@Serializable
internal class SeasonDetailDto(
    @SerialName("season_number") val seasonNumber: Int? = null,
    val episodes: List<EpisodeDto> = emptyList(),
)

// ---- F4/F5: logo, rating, collection ---------------------------------------------------

@Serializable
internal class ImageDto(
    @SerialName("file_path") val filePath: String? = null,
    @SerialName("iso_639_1") val language: String? = null,
    @SerialName("vote_average") val voteAverage: Double = 0.0,
    @SerialName("vote_count") val voteCount: Int = 0,
    val width: Int = 0,
    @SerialName("aspect_ratio") val aspectRatio: Double = 0.0,
)

/** Logos, backdrops and posters (the latter two for the text-free backdrop and the text-free poster to crop). */
@Serializable
internal class ImagesDto(
    val logos: List<ImageDto> = emptyList(),
    val backdrops: List<ImageDto> = emptyList(),
    val posters: List<ImageDto> = emptyList(),
)

@Serializable
internal class CollectionDto(
    val id: Int,
    val name: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
)

/** The movie's `release_dates`: per country, the releases with rating and type (3 = theatrical). */
@Serializable
internal class ReleaseDatesDto(val results: List<ReleaseDatesCountryDto> = emptyList())

@Serializable
internal class ReleaseDatesCountryDto(
    @SerialName("iso_3166_1") val country: String? = null,
    @SerialName("release_dates") val releaseDates: List<ReleaseDateDto> = emptyList(),
)

@Serializable
internal class ReleaseDateDto(val certification: String? = null, val type: Int = 0)

/** The show's `content_ratings`: one rating per country. */
@Serializable
internal class ContentRatingsDto(val results: List<ContentRatingDto> = emptyList())

@Serializable
internal class ContentRatingDto(
    @SerialName("iso_3166_1") val country: String? = null,
    val rating: String? = null,
)
