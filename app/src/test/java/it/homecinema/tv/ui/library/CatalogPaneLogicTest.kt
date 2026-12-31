package it.homecinema.tv.ui.library

import it.homecinema.tv.library.model.CollectionRef
import it.homecinema.tv.ui.catalog.AlphaIndex
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.IndexEntry
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.catalog.item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IndexNavTest {
    // # from 0, A from 2, B from 4, C from 5 (as in AlphaIndexTest).
    private val index = listOf(IndexEntry('#', 0), IndexEntry('A', 2), IndexEntry('B', 4), IndexEntry('C', 5))

    @Test fun letterOfTheEntry() {
        assertEquals('#', IndexNav.letterFor(index, 0))
        assertEquals('#', IndexNav.letterFor(index, 1))
        assertEquals('A', IndexNav.letterFor(index, 2))
        assertEquals('A', IndexNav.letterFor(index, 3))
        assertEquals('B', IndexNav.letterFor(index, 4))
        assertEquals('C', IndexNav.letterFor(index, 5))
        assertEquals('C', IndexNav.letterFor(index, 40))
    }

    @Test fun positionInTheIndex() {
        assertEquals(0, IndexNav.positionFor(index, 0))
        assertEquals(1, IndexNav.positionFor(index, 3))
        assertEquals(3, IndexNav.positionFor(index, 99))
        // Before the first entry (an index that does not start at 0): stays on the first letter.
        assertEquals(0, IndexNav.positionFor(listOf(IndexEntry('B', 3)), 0))
    }

    @Test fun emptyIndex() {
        assertNull(IndexNav.letterFor(emptyList(), 0))
        assertEquals(-1, IndexNav.positionFor(emptyList(), 0))
        assertNull(IndexNav.targetIndex(emptyList(), 'A'))
    }

    @Test fun targetOfTheLetter() {
        assertEquals(0, IndexNav.targetIndex(index, '#'))
        assertEquals(2, IndexNav.targetIndex(index, 'A'))
        assertEquals(5, IndexNav.targetIndex(index, 'C'))
        assertNull(IndexNav.targetIndex(index, 'D'))
    }

    @Test fun roundTripWithAlphaIndex() {
        val entries = listOf("1917", "Alien", "Babylon", "Back to Black", "Contact", "Le città di pianura")
            .map { GridEntry.Single(item(key = "m:$it", title = it)) }
            .sortedBy { it.sortKey }
        val built = AlphaIndex.build(entries)
        for (e in built) {
            val target = IndexNav.targetIndex(built, e.letter)!!
            assertEquals(e.letter, IndexNav.letterFor(built, target))
            assertEquals(e.letter, AlphaIndex.letterOf(entries[target].sortKey))
        }
        entries.forEachIndexed { i, entry ->
            assertEquals(AlphaIndex.letterOf(entry.sortKey), IndexNav.letterFor(built, i))
        }
    }
}

class CatalogCountTest {
    private fun movie(title: String) = item(key = "m:$title", title = title)

    @Test fun moviesAndCollections() {
        val col = GridEntry.Collection(
            ref = CollectionRef(1, "Ritorno al futuro"),
            posterUrl = null,
            members = listOf(movie("Ritorno al futuro"), movie("Ritorno al futuro II"), movie("Ritorno al futuro III")),
        )
        val entries = listOf(GridEntry.Single(movie("Alien")), col, GridEntry.Single(movie("Contact")))
        // Movies inside collections count: 2 singles + 3 members.
        assertEquals(CatalogCount(movies = 5, shows = 0, collections = 1), CatalogCount.of(entries))
    }

    @Test fun shows() {
        val entries = (1..3).map { GridEntry.Single(item(key = "s:$it", title = "Show $it", type = MediaType.SHOW)) }
        assertEquals(CatalogCount(movies = 0, shows = 3, collections = 0), CatalogCount.of(entries))
    }

    @Test fun empty() {
        assertEquals(CatalogCount(0, 0, 0), CatalogCount.of(emptyList()))
    }
}

class EntryImagesTest {
    @Test fun collectionWithoutPosterUsesTheFirstMovie() {
        val col = GridEntry.Collection(
            ref = CollectionRef(1, "X"),
            posterUrl = null,
            members = listOf(item(key = "a", title = "A", posterUrl = "p-a"), item(key = "b", title = "B", posterUrl = "p-b")),
        )
        assertEquals("p-a", gridPosterOf(col))
        assertEquals("col", gridPosterOf(col.copy(posterUrl = "col")))
    }

    @Test fun keysToIndex() {
        val entries = listOf("A", "B", "C").map { GridEntry.Single(item(key = it, title = it)) }
        assertEquals(mapOf("A" to 0, "B" to 1, "C" to 2), indexByKey(entries))
    }
}

class ViewRestoreTest {
    private val entries = listOf("A", "B", "C").map { GridEntry.Single(item(key = "m:$it", title = it)) }
    private val keyIndex = indexByKey(entries)

    @Test
    fun `a card that is gone leaves the focus to the one now in its place`() {
        val keyIndex = mapOf("m:A" to 0, "m:B" to 1, "m:C" to 2)
        assertEquals(1, restoreIndexOf("m:gone", true, keyIndex, 1))
        assertEquals(2, restoreIndexOf("m:gone", true, keyIndex, 3))
        assertEquals(0, restoreIndexOf("m:gone", true, emptyMap(), 3))
    }

    @Test fun usesTheEntryOrder() {
        assertEquals(0, restoreIndexOf("m:A", true, keyIndex))
        assertEquals(1, restoreIndexOf("m:B", true, keyIndex))
        assertEquals(2, restoreIndexOf("m:C", false, keyIndex))
    }

    @Test fun missingOrUnknownKey() {
        assertEquals(0, restoreIndexOf(null, true, keyIndex))
        assertEquals(0, restoreIndexOf("m:Z", true, keyIndex))
        assertEquals(-1, restoreIndexOf(null, false, keyIndex))
        assertEquals(-1, restoreIndexOf("m:Z", false, keyIndex))
    }
}
