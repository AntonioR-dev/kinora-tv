package it.homecinema.tv.ui.catalog

/**
 * Catalog view per section (docs/UI_DESIGN.md §A.3): list with an A–Z index, poster grid, 16:9 tiles.
 * OK on the toggle or the MENU key switches to the next one with [next] (List → Grid → Tiles → List).
 */
enum class CatalogView {
    LIST, GRID, WIDE;

    fun next(): CatalogView = entries[(ordinal + 1) % entries.size]

    companion object {
        /**
         * The view to use: the saved one ([stored], the enum name) if valid; otherwise the
         * old boolean preference ([legacyList] `true` = list), then the grid.
         */
        fun resolve(stored: String?, legacyList: Boolean?): CatalogView =
            entries.firstOrNull { it.name == stored } ?: if (legacyList == true) LIST else GRID
    }
}
