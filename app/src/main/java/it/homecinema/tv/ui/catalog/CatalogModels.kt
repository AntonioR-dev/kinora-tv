package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.model.CollectionRef
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.tmdb.MetadataLanguage
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress

enum class MediaType { MOVIE, SHOW }

/**
 * Movie or show ready for the UI. [title]: TMDb title if available, otherwise the local one;
 * [sortKey]: see [SortKey]; [seasonCount]: local seasons (shows only); [unmatched]: no metadata.
 * In the 16:9 tile the backdrop and logo ([wideArtUrl], [logoSmallUrl]) are used only when both are present;
 * otherwise the tile shows the cropped poster ([posterCropUrl]) or just the title.
 */
data class CatalogItem(
    val key: String,
    val type: MediaType,
    val title: String,
    val sortKey: String,
    val year: Int?,
    val posterUrl: String?,
    val posterLargeUrl: String?,
    val backdropUrl: String?,
    val backdropSmallUrl: String?,
    val logoUrl: String?,
    val genres: List<String>,
    val runtimeMin: Int?,
    val seasonCount: Int?,
    val collection: CollectionRef?,
    val tmdbId: Int?,
    val addedMs: Long,
    val unmatched: Boolean,
    /** 16:9 backdrop without text for the tiles; null = the title does not appear in the tiles view. */
    val wideArtUrl: String? = null,
    /** Small logo (w300) to draw inside the 16:9 tile. */
    val logoSmallUrl: String? = null,
    /** Poster (w500) to crop into the 16:9 tile when the backdrop or logo is missing. */
    val posterCropUrl: String? = null,
    /** Language of the metadata ([title] and [sortKey] come from it); null = saved before the setting existed (it-IT). */
    val metaLanguage: String? = null,
)

/** What the 16:9 tile of an entry draws: backdrop with logo, cropped poster, or just the title. */
sealed interface WideArt {
    data class Backdrop(val imageUrl: String, val logoUrl: String) : WideArt
    data class Poster(val posterUrl: String) : WideArt
    data object Text : WideArt
}

/** Grid or list entry: a single item or a collection (key `"c:<id>"`). */
sealed interface GridEntry {
    val key: String
    val sortKey: String
    val title: String

    data class Single(val item: CatalogItem) : GridEntry {
        override val key: String get() = item.key
        override val sortKey: String get() = item.sortKey
        override val title: String get() = item.title
    }

    /** [members] ordered by year. */
    data class Collection(
        val ref: CollectionRef,
        val posterUrl: String?,
        val members: List<CatalogItem>,
        val posterCropUrl: String? = null,
        /** Language of the collection name, for [sortKey] (that of the members' metadata). */
        val language: String = MetadataLanguage.LEGACY,
    ) : GridEntry {
        override val key: String get() = "c:${ref.id}"
        override val sortKey: String = SortKey.of(ref.name, language)
        override val title: String get() = ref.name
    }
}

/** Letter of the A–Z index ('#' for digits) and the position of its first entry. */
data class IndexEntry(val letter: Char, val firstIndex: Int)

/**
 * "Continue watching" tile. Episode: [title] = show, [subtitle] = "S1 E3 · Title";
 * movie: [subtitle] null. [fraction] is null if the duration is unknown.
 * [upNext]: "next episode" suggestion (never started, [subtitle] = short code only, [fraction] null).
 */
data class ContinueItem(
    val ref: MediaRef,
    val itemKey: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val fraction: Float?,
    val upNext: Boolean = false,
)

data class HomeModel(
    val continueWatching: List<ContinueItem>,
    val movies: List<CatalogItem>,
    val shows: List<CatalogItem>,
    val favorites: List<CatalogItem>,
    val heroPool: List<CatalogItem>,
)

data class CastUi(val name: String, val character: String?, val photoUrl: String?)

data class MovieDetailModel(
    val item: CatalogItem,
    val overview: String?,
    val certification: String?,
    val rating: Double?,
    val tech: TechInfo,
    val files: List<FileRef>,
    val cast: List<CastUi>,
    val ref: MediaRef,
    val isFavorite: Boolean,
    val isWatched: Boolean,
    val progress: Progress?,
)

data class EpisodeUi(
    val ref: MediaRef,
    val season: Int,
    val episode: Int?,
    val code: String,
    val title: String?,
    val overview: String?,
    val stillUrl: String?,
    val file: FileRef,
    val fraction: Float?,
    val watched: Boolean,
    /** Position to resume from (ms), null when there is no progress. */
    val resumeMs: Long? = null,
)

/** Season with local files; season 0 ("Specials") goes last. [name] comes from the TMDb metadata. */
data class SeasonUi(val number: Int, val name: String?, val episodes: List<EpisodeUi>)

/** [startSeason]/[startEpisodeKey]: starting episode (docs/METADATA_PLAN.md §1.5); [startEpisodeKey] is its mediaKey. */
data class ShowDetailModel(
    val item: CatalogItem,
    val overview: String?,
    val certification: String?,
    val seasons: List<SeasonUi>,
    val startSeason: Int,
    val startEpisodeKey: String?,
    val cast: List<CastUi>,
    val ref: MediaRef,
    val isFavorite: Boolean,
    val allWatched: Boolean,
)

/**
 * Technical information inferred from the file name (see `TechTags`). Languages as uppercase
 * ISO 639-1 codes ("IT", "EN"), in the order they appear.
 */
data class TechInfo(
    val resolution: String?,
    val hdr: String?,
    val audio: String?,
    val channels: String?,
    val audioLangs: List<String>,
    val subLangs: List<String>,
) {
    companion object {
        val EMPTY = TechInfo(null, null, null, null, emptyList(), emptyList())
    }
}
