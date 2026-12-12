package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.tmdb.MetadataLanguage

/**
 * Groups the movies of the same TMDb collection (same [CatalogItem.collection] id) into a single
 * [GridEntry.Collection] entry when at least 2 of them are present locally; members are ordered by
 * year. The result is sorted by sortKey (the collection under its own name).
 */
object CollectionGrouper {
    const val MIN_MEMBERS = 2

    private val MEMBER_ORDER = compareBy<CatalogItem, Int?>(nullsLast()) { it.year }
        .thenBy { it.sortKey }
        .thenBy { it.key }

    fun group(items: List<CatalogItem>): List<GridEntry> {
        val unique = items.distinctBy { it.key }
        val byCollection = unique.filter { it.collection != null }.groupBy { it.collection!!.id }
        val done = HashSet<Int>()
        val out = ArrayList<GridEntry>(unique.size)
        for (item in unique) {
            val col = item.collection
            val members = col?.let { byCollection[it.id] }
            if (col != null && members != null && members.size >= MIN_MEMBERS) {
                if (done.add(col.id)) out += collectionOf(members)
            } else {
                out += GridEntry.Single(item)
            }
        }
        return out.sortedWith(compareBy({ it.sortKey }, { it.key }))
    }

    private fun collectionOf(members: List<CatalogItem>): GridEntry.Collection {
        val sorted = members.sortedWith(MEMBER_ORDER)
        // The reference that has a poster, if any member has one.
        val ref = members.firstNotNullOfOrNull { m -> m.collection?.takeIf { !it.posterPath.isNullOrBlank() } }
            ?: members.first().collection!!
        val poster = CatalogImages.poster(ref.posterPath) ?: sorted.firstNotNullOfOrNull { it.posterUrl }
        val posterCrop = CatalogImages.posterCrop(ref.posterPath) ?: sorted.firstNotNullOfOrNull { it.posterCropUrl }
        // The collection name comes from the same TMDb language as the members' titles.
        val language = sorted.firstNotNullOfOrNull { it.metaLanguage } ?: MetadataLanguage.LEGACY
        return GridEntry.Collection(ref = ref, posterUrl = poster, members = sorted, posterCropUrl = posterCrop, language = language)
    }
}
