package it.homecinema.tv.library.model

import kotlinx.serialization.Serializable

/**
 * TMDb metadata of the library in one language, kept aside (`library/meta-<tag>.json`) so that going back to
 * that language downloads nothing (docs/PROFILES_PLAN.md §2). Keyed by TMDb id.
 */
@Serializable
data class MetaCacheFile(
    val version: Int = 1,
    val language: String,
    val movies: Map<Int, MovieMeta> = emptyMap(),
    val shows: Map<Int, CachedShow> = emptyMap(),
)

/** [absent]: local episodes that had no metadata in this language, so there is no text to show for them. */
@Serializable
data class CachedShow(
    val meta: ShowMeta,
    val episodes: List<EpisodeMeta> = emptyList(),
    val absent: List<EpisodeNumber> = emptyList(),
)

@Serializable
data class EpisodeNumber(val season: Int, val episode: Int)
