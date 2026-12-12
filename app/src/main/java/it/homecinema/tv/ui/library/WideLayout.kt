package it.homecinema.tv.ui.library

import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.WideArt

/** Cell of the tiles view: the entry and what its 16:9 tile draws ([art]). */
data class WideCell(val entry: GridEntry, val art: WideArt) {
    val key: String get() = entry.key
}

/**
 * Cells of the tiles view, in the same order as the entries: a single list of equal tiles.
 * [firstRowCount]: cells in the first row, used for upward focus.
 */
data class WideLayout(val cells: List<WideCell>, val firstRowCount: Int) {
    /** Tiles with a backdrop and logo (for the coverage log). */
    val wideCount: Int = cells.count { it.art is WideArt.Backdrop }
}

/** Building the tiles view (docs/UI_DESIGN.md §A.3); pure functions. */
object WideLayouts {
    /** Tiles per row. */
    const val COLUMNS = 4

    /**
     * Rule for the backdrop with logo (grid and Home rows): textless backdrop AND small logo,
     * both non-blank. Without them, the tile shows the cropped poster or just the title.
     */
    fun isWideEligible(item: CatalogItem): Boolean =
        !item.wideArtUrl.isNullOrBlank() && !item.logoSmallUrl.isNullOrBlank()

    /** Content of a title's tile: backdrop with logo, otherwise cropped poster, otherwise text. */
    fun artOf(item: CatalogItem): WideArt = when {
        isWideEligible(item) -> WideArt.Backdrop(item.wideArtUrl!!, item.logoSmallUrl!!)
        !item.posterCropUrl.isNullOrBlank() -> WideArt.Poster(item.posterCropUrl)
        else -> WideArt.Text
    }

    /** Content of an entry's tile; collections have no logo: poster (or a member's poster) or text. */
    fun artOf(e: GridEntry): WideArt = when (e) {
        is GridEntry.Single -> artOf(e.item)
        is GridEntry.Collection -> {
            val url = e.posterCropUrl?.takeIf { it.isNotBlank() }
                ?: e.members.firstNotNullOfOrNull { it.posterCropUrl?.takeIf(String::isNotBlank) }
            if (url != null) WideArt.Poster(url) else WideArt.Text
        }
    }

    /** [entries] already sorted: the input order is preserved. */
    fun of(entries: List<GridEntry>): WideLayout =
        WideLayout(entries.map { WideCell(it, artOf(it)) }, minOf(COLUMNS, entries.size))
}
