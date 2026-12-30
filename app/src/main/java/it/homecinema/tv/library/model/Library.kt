package it.homecinema.tv.library.model

import kotlinx.serialization.Serializable

/** Version of the TMDb metadata stored in [MovieMeta.metaSchema] and [ShowMeta.metaSchema]. */
object MetaSchema {
    /**
     * 1 = phase F2 metadata (no logo, certification, collection); 2 = F4/F5; 3 = backdrop without text
     * ([MovieMeta.textlessBackdropPath], [ShowMeta.textlessBackdropPath]); 4 = nearly square logos
     * (aspect ratio >= 0.90, see `LogoPicker`); 5 = poster without text
     * ([MovieMeta.textlessPosterPath], [ShowMeta.textlessPosterPath]) for the tiles cropped from the poster;
     * 6 = original language ([MovieMeta.originalLanguage], [ShowMeta.originalLanguage]).
     *
     * Raising the number triggers a single detail call for every already matched title,
     * with no searches (see `MetadataEnricher.needsRefresh`).
     */
    const val CURRENT = 6
}

@Serializable
data class Library(
    val version: Int = 1,
    val sourceId: String,
    val lastScanMs: Long? = null,
    val movies: List<MovieItem> = emptyList(),
    val shows: List<ShowItem> = emptyList(),
    val searchCache: Map<String, CachedSearch> = emptyMap(),
    /** The last scan could not read some folders: the source is rescanned the next time it is activated. */
    val partialScan: Boolean = false,
    /** What the last scan was allowed to read (a `StorageAccess` name); null for sources without access levels. */
    val scanAccess: String? = null,
    /** Videos the last reading found but cannot play, such as one split into several files. */
    val leftOut: Int = 0,
    /**
     * By item key, the TMDb ids of fixes that a reset removed: history must not keep them for that key
     * (mandatory default).
     */
    val droppedIds: Map<String, Set<Int>> = emptyMap(),
)

@Serializable
data class FileRef(val path: String, val size: Long, val modifiedMs: Long)

@Serializable
enum class MatchStatus { PENDING, MATCHED, LOW_CONFIDENCE, NOT_FOUND, NO_KEY, ERROR }

@Serializable
data class MatchState(
    val status: MatchStatus = MatchStatus.PENDING,
    val attempts: Int = 0,
    val lastAttemptMs: Long? = null,
    val candidateIds: List<Int> = emptyList(),
)

@Serializable
data class CastMember(val name: String, val character: String? = null, val profilePath: String? = null)

@Serializable
data class MovieMeta(
    val tmdbId: Int,
    val title: String,
    val originalTitle: String?,
    val overview: String?,
    val releaseDate: String?,
    val runtimeMin: Int?,
    val genres: List<String>,
    val posterPath: String?,
    val backdropPath: String?,
    val cast: List<CastMember>,
    val voteAverage: Double?,
    val fetchedMs: Long,
    // F4/F5: all have a default value, so files saved in F2 stay readable.
    val logoPath: String? = null,
    val certification: String? = null,
    val collection: CollectionRef? = null,
    val metaSchema: Int = 1,
    // 4K graphics: backdrop without text for the 16:9 tiles. The default value is mandatory,
    // otherwise a file saved in F4 can no longer be read.
    val textlessBackdropPath: String? = null,
    // Poster without text, to crop into the 16:9 tiles (same mandatory default).
    val textlessPosterPath: String? = null,
    // Language the metadata was fetched in (BCP-47, e.g. "en-US"). null = saved before the setting existed = "it-IT".
    val metaLanguage: String? = null,
    // TMDb `original_language` (ISO 639-1); null = unknown (mandatory default, like the fields above).
    val originalLanguage: String? = null,
)

/** TMDb collection (`belongs_to_collection`). */
@Serializable
data class CollectionRef(
    val id: Int,
    val name: String,
    val posterPath: String? = null,
    val backdropPath: String? = null,
)

@Serializable
data class MovieItem(
    val key: String,
    val localTitle: String,
    val year: Int?,
    val altTitles: List<String> = emptyList(),
    val files: List<FileRef>,
    val addedMs: Long,
    val meta: MovieMeta? = null,
    val match: MatchState = MatchState(),
    /** Titles merged into this one, rebuilt at each scan (mandatory default: older files have none). */
    val absorbed: List<AbsorbedTitle> = emptyList(),
)

@Serializable
data class EpisodeMeta(
    val season: Int,
    val episode: Int,
    val title: String?,
    val overview: String?,
    val stillPath: String?,
    val airDate: String?,
    val runtimeMin: Int? = null,
)

@Serializable
data class EpisodeItem(
    val file: FileRef,
    val season: Int,
    val episode: Int?,
    val episodeEnd: Int?,
    val meta: EpisodeMeta? = null,
)

@Serializable
data class SeasonMeta(val number: Int, val name: String?, val overview: String?, val posterPath: String?, val episodeCount: Int?)

@Serializable
data class ShowMeta(
    val tmdbId: Int,
    val title: String,
    val originalTitle: String?,
    val overview: String?,
    val firstAirYear: Int?,
    val genres: List<String>,
    val posterPath: String?,
    val backdropPath: String?,
    val cast: List<CastMember>,
    val seasons: List<SeasonMeta>,
    val fetchedMs: Long,
    // F4/F5: all have a default value, so files saved in F2 stay readable.
    val logoPath: String? = null,
    val certification: String? = null,
    val voteAverage: Double? = null,
    val numberOfSeasons: Int? = null,
    val metaSchema: Int = 1,
    // 4K graphics: backdrop without text (see MovieMeta).
    val textlessBackdropPath: String? = null,
    // Poster without text (see MovieMeta).
    val textlessPosterPath: String? = null,
    // Language of the metadata (see MovieMeta).
    val metaLanguage: String? = null,
    // Original language of the show (see MovieMeta).
    val originalLanguage: String? = null,
)

@Serializable
data class ShowItem(
    val key: String,
    val localTitle: String,
    val year: Int?,
    val altTitles: List<String> = emptyList(),
    val episodes: List<EpisodeItem>,
    val addedMs: Long,
    val meta: ShowMeta? = null,
    val match: MatchState = MatchState(),
    /** Titles merged into this one, rebuilt at each scan (mandatory default: older files have none). */
    val absorbed: List<AbsorbedTitle> = emptyList(),
)

@Serializable
data class CachedSearch(val ids: List<Int>, val atMs: Long)
