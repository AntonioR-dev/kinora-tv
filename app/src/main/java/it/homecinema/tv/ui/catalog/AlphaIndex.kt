package it.homecinema.tv.ui.catalog

/** A–Z index of the list: only the letters that are present; '#' for digits and other characters. */
object AlphaIndex {
    fun letterOf(sortKey: String): Char {
        val c = sortKey.firstOrNull() ?: return '#'
        return when (c) {
            in 'a'..'z' -> c.uppercaseChar()
            in 'A'..'Z' -> c
            else -> '#'
        }
    }

    /** [entries] already sorted by [GridEntry.sortKey]; one entry per letter with the index of its first item. */
    fun build(entries: List<GridEntry>): List<IndexEntry> {
        val seen = HashSet<Char>()
        val out = ArrayList<IndexEntry>()
        entries.forEachIndexed { i, e ->
            val letter = letterOf(e.sortKey)
            if (seen.add(letter)) out += IndexEntry(letter, i)
        }
        return out
    }
}
