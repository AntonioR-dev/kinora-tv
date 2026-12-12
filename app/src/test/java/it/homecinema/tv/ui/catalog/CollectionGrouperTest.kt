package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.model.CollectionRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionGrouperTest {
    private val btf = CollectionRef(264, "Ritorno al futuro - Collezione", posterPath = "/btf.jpg")
    private val alien = CollectionRef(8091, "Alien - Collezione")

    @Test fun singleMemberIsNotGrouped() {
        val out = CollectionGrouper.group(listOf(item("m:1", "Alien", 1979, alien), item("m:2", "Contact", 1997)))
        assertEquals(listOf("m:1", "m:2"), out.map { it.key })
        assertTrue(out.all { it is GridEntry.Single })
    }

    @Test fun threeMembersFormOneCollectionOrderedByYear() {
        val out = CollectionGrouper.group(
            listOf(
                item("m:3", "Ritorno al futuro - Parte III", 1990, btf),
                item("m:1", "Ritorno al futuro", 1985, btf),
                item("m:2", "Ritorno al futuro - Parte II", 1989, btf),
                item("m:9", "Contact", 1997),
            ),
        )
        assertEquals(2, out.size)
        val col = out.single { it is GridEntry.Collection } as GridEntry.Collection
        assertEquals("c:264", col.key)
        assertEquals("Ritorno al futuro - Collezione", col.title)
        assertEquals(listOf(1985, 1989, 1990), col.members.map { it.year })
        assertEquals("https://image.tmdb.org/t/p/w342/btf.jpg", col.posterUrl)
        assertEquals("https://image.tmdb.org/t/p/w500/btf.jpg", col.posterCropUrl)
    }

    @Test fun groupIsSortedByTheCollectionName() {
        val out = CollectionGrouper.group(
            listOf(
                item("m:1", "Back to the Future", 1985, btf),
                item("m:2", "Back to the Future Part II", 1989, btf),
                item("m:5", "Blade Runner", 1982),
                item("m:6", "Zodiac", 2007),
                item("m:7", "Rocky", 1976),
            ),
        )
        // "ritorno al futuro collezione" comes before "rocky".
        assertEquals(listOf("m:5", "c:264", "m:7", "m:6"), out.map { it.key })
    }

    @Test fun missingYearGoesLastAndDuplicatesAreIgnored() {
        val out = CollectionGrouper.group(
            listOf(
                item("m:1", "Alien", null, alien),
                item("m:2", "Aliens", 1986, alien),
                item("m:2", "Aliens", 1986, alien),
            ),
        )
        val col = out.single() as GridEntry.Collection
        assertEquals(listOf("m:2", "m:1"), col.members.map { it.key })
    }

    @Test fun withoutCollectionPosterUsesTheFirstMembersPoster() {
        val out = CollectionGrouper.group(
            listOf(item("m:2", "Aliens", 1986, alien, posterUrl = "p2"), item("m:1", "Alien", 1979, alien, posterUrl = "p1")),
        )
        assertEquals("p1", (out.single() as GridEntry.Collection).posterUrl)
    }

    @Test fun collectionCropFallsBackToTheFirstMember() {
        val members = listOf(
            item("m:2", "Aliens", 1986, alien).copy(posterCropUrl = "c2"),
            item("m:1", "Alien", 1979, alien).copy(posterCropUrl = "c1"),
        )
        assertEquals("c1", (CollectionGrouper.group(members).single() as GridEntry.Collection).posterCropUrl)
        assertNull((CollectionGrouper.group(members.map { it.copy(posterCropUrl = null) }).single() as GridEntry.Collection).posterCropUrl)
    }
}
