package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.model.CollectionRef

/** Test CatalogItem for the catalog tests. */
internal fun item(
    key: String,
    title: String,
    year: Int? = null,
    collection: CollectionRef? = null,
    posterUrl: String? = null,
    type: MediaType = MediaType.MOVIE,
) = CatalogItem(
    key = key, type = type, title = title, sortKey = SortKey.of(title), year = year,
    posterUrl = posterUrl, posterLargeUrl = null, backdropUrl = null, backdropSmallUrl = null, logoUrl = null,
    genres = emptyList(), runtimeMin = null, seasonCount = null, collection = collection, tmdbId = null,
    addedMs = 0L, unmatched = false,
)
