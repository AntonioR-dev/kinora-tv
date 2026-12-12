package it.homecinema.tv.ui.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlphaIndexTest {
    private fun entry(title: String) = GridEntry.Single(item(key = "m:$title", title = title))

    @Test fun letterFromTheKey() {
        assertEquals('C', AlphaIndex.letterOf("citta di pianura"))
        assertEquals('#', AlphaIndex.letterOf("1917"))
        assertEquals('#', AlphaIndex.letterOf(""))
        assertEquals('#', AlphaIndex.letterOf("ørsted"))
    }

    @Test fun onlyPresentLettersWithTheirFirstIndex() {
        val entries = listOf("1917", "2001 Odissea", "Alien", "A Complete Unknown", "Le città di pianura", "Contact", "The Batman")
            .map(::entry)
            .sortedBy { it.sortKey }
        // 1917, 2001, a complete unknown, alien, batman, citta, contact
        val index = AlphaIndex.build(entries)
        assertEquals(
            listOf(IndexEntry('#', 0), IndexEntry('A', 2), IndexEntry('B', 4), IndexEntry('C', 5)),
            index,
        )
        assertTrue(index.none { it.letter == 'D' || it.letter == 'T' || it.letter == 'L' })
    }

    @Test fun collectionUsesItsOwnName() {
        val col = GridEntry.Collection(
            ref = it.homecinema.tv.library.model.CollectionRef(1, "Ritorno al futuro - Collezione"),
            posterUrl = null,
            members = emptyList(),
        )
        assertEquals(listOf(IndexEntry('R', 0)), AlphaIndex.build(listOf(col)))
    }

    @Test fun emptyEntries() {
        assertTrue(AlphaIndex.build(emptyList()).isEmpty())
    }
}
