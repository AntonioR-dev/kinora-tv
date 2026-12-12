package it.homecinema.tv.ui.library

import it.homecinema.tv.library.model.CollectionRef
import it.homecinema.tv.ui.catalog.GridEntry
import it.homecinema.tv.ui.catalog.WideArt
import it.homecinema.tv.ui.catalog.item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WideLayoutTest {

    private fun wide(title: String) =
        GridEntry.Single(item(key = "m:$title", title = title).copy(wideArtUrl = "art-$title", logoSmallUrl = "logo-$title"))

    private fun plain(title: String) = GridEntry.Single(item(key = "m:$title", title = title))

    private fun cropped(title: String) = GridEntry.Single(item(key = "m:$title", title = title).copy(posterCropUrl = "crop-$title"))

    private fun collection(id: Int, name: String, crop: String? = null, memberCrop: String? = null) = GridEntry.Collection(
        ref = CollectionRef(id, name),
        posterUrl = null,
        members = listOf(
            item(key = "m:$name 1", title = "$name 1").copy(posterCropUrl = memberCrop),
            item(key = "m:$name 2", title = "$name 2"),
        ),
        posterCropUrl = crop,
    )

    @Test fun backdropAndLogoBecomeATileWithLogo() {
        val cell = WideLayouts.of(listOf(wide("A"))).cells.single()
        assertEquals(WideArt.Backdrop("art-A", "logo-A"), cell.art)
        assertEquals("m:A", cell.key)
    }

    @Test fun sharedRuleForTheTile() {
        val base = item(key = "m:x", title = "X")
        assertFalse(WideLayouts.isWideEligible(base))
        assertFalse(WideLayouts.isWideEligible(base.copy(wideArtUrl = "art")))
        assertFalse(WideLayouts.isWideEligible(base.copy(logoSmallUrl = "logo")))
        assertFalse(WideLayouts.isWideEligible(base.copy(wideArtUrl = "art", logoSmallUrl = " ")))
        assertFalse(WideLayouts.isWideEligible(base.copy(wideArtUrl = "", logoSmallUrl = "logo")))
        assertTrue(WideLayouts.isWideEligible(base.copy(wideArtUrl = "art", logoSmallUrl = "logo")))
    }

    @Test fun withoutBackdropOrLogoCroppedPosterOrText() {
        val base = item(key = "m:x", title = "X")
        val crop = "crop"
        assertEquals(WideArt.Poster(crop), WideLayouts.artOf(base.copy(posterCropUrl = crop)))
        assertEquals(WideArt.Poster(crop), WideLayouts.artOf(base.copy(wideArtUrl = "art", posterCropUrl = crop)))
        assertEquals(WideArt.Poster(crop), WideLayouts.artOf(base.copy(logoSmallUrl = "logo", posterCropUrl = crop)))
        assertEquals(WideArt.Poster(crop), WideLayouts.artOf(base.copy(wideArtUrl = " ", logoSmallUrl = "", posterCropUrl = crop)))
        assertEquals(WideArt.Text, WideLayouts.artOf(base))
        assertEquals(WideArt.Text, WideLayouts.artOf(base.copy(wideArtUrl = "art")))
        assertEquals(WideArt.Text, WideLayouts.artOf(base.copy(posterCropUrl = " ")))
        // Backdrop and logo win over the poster.
        assertEquals(
            WideArt.Backdrop("art", "logo"),
            WideLayouts.artOf(base.copy(wideArtUrl = "art", logoSmallUrl = "logo", posterCropUrl = crop)),
        )
    }

    @Test fun collectionsOwnPosterThenAMembersThenText() {
        assertEquals(WideArt.Poster("own"), WideLayouts.artOf(collection(1, "Saga", crop = "own", memberCrop = "m")))
        assertEquals(WideArt.Poster("m"), WideLayouts.artOf(collection(1, "Saga", memberCrop = "m")))
        assertEquals(WideArt.Text, WideLayouts.artOf(collection(1, "Saga")))
        assertEquals(WideArt.Text, WideLayouts.artOf(collection(1, "Saga", crop = " ")))
        assertEquals(WideArt.Poster("m"), WideLayouts.artOf(collection(1, "Saga", crop = " ", memberCrop = "m")))
    }

    @Test fun orderIsPreserved() {
        val entries = listOf(wide("A"), plain("B"), collection(7, "C"), wide("D"), cropped("E"), wide("F"))
        val layout = WideLayouts.of(entries)
        assertEquals(listOf("m:A", "m:B", "c:7", "m:D", "m:E", "m:F"), layout.cells.map { it.key })
        assertEquals(
            listOf<Class<*>>(
                WideArt.Backdrop::class.java, WideArt.Text::class.java, WideArt.Text::class.java,
                WideArt.Backdrop::class.java, WideArt.Poster::class.java, WideArt.Backdrop::class.java,
            ),
            layout.cells.map { it.art::class.java },
        )
        assertEquals(3, layout.wideCount)
    }

    @Test fun noHeaderKeys() {
        val layout = WideLayouts.of(listOf(plain("A"), wide("B"), collection(2, "C")))
        assertTrue(layout.cells.none { it.key.startsWith("h:") })
        assertEquals(3, layout.cells.size)
    }

    @Test fun firstRowCells() {
        assertEquals(0, WideLayouts.of(emptyList()).firstRowCount)
        assertEquals(3, WideLayouts.of((1..3).map { plain("P$it") }).firstRowCount)
        assertEquals(4, WideLayouts.of((1..9).map { wide("W$it") }).firstRowCount)
    }

    @Test fun countOfTilesWithBackdrop() {
        assertEquals(0, WideLayouts.of(emptyList()).wideCount)
        assertEquals(0, WideLayouts.of(listOf(plain("A"), cropped("B"))).wideCount)
        assertEquals(2, WideLayouts.of(listOf(wide("A"), cropped("B"), wide("C"))).wideCount)
    }
}
