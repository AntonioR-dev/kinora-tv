package it.homecinema.tv.ui.home

import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.ContinueItem
import it.homecinema.tv.ui.catalog.HomeModel
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.catalog.item
import it.homecinema.tv.ui.library.CompactStatus
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.source.SourceProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLogicTest {

    // --- Rotator -----------------------------------------------------------------------

    @Test fun nextAdvancesAndWrapsAround() {
        assertEquals(1, HeroRotator.next(0, 3))
        assertEquals(2, HeroRotator.next(1, 3))
        assertEquals(0, HeroRotator.next(2, 3))
    }

    @Test fun nextWithEmptyOrSinglePool() {
        assertEquals(0, HeroRotator.next(0, 0))
        assertEquals(0, HeroRotator.next(5, 0))
        assertEquals(0, HeroRotator.next(0, 1))
    }

    @Test fun savedIndexBroughtWithinBounds() {
        assertEquals(1, HeroRotator.clampIndex(4, 3))
        assertEquals(0, HeroRotator.clampIndex(7, 0))
        assertEquals(2, HeroRotator.clampIndex(-1, 3))
    }

    @Test fun preloadTwoSecondsBefore() {
        assertEquals(7_000L, HeroRotator.waitBeforePreload(9_000L))
        assertEquals(2_000L, HeroRotator.preloadLead(9_000L))
        // Interval shorter than the lead time: preload immediately and change at the end of the interval.
        assertEquals(0L, HeroRotator.waitBeforePreload(1_500L))
        assertEquals(1_500L, HeroRotator.preloadLead(1_500L))
    }

    @Test fun dailySeedChangesOnlyAtUtcMidnight() {
        val day = 86_400_000L
        assertEquals(HeroRotator.daySeed(20_000 * day), HeroRotator.daySeed(20_000 * day + day - 1))
        assertEquals(HeroRotator.daySeed(20_000 * day) + 1, HeroRotator.daySeed(20_001 * day))
    }

    @Test fun poolOrderKeptWithoutDuplicates() {
        // The pool arrives already shuffled by CatalogMapper (logo first): the rotator does not reshuffle it.
        val pool = listOf(item("m:3", "C"), item("m:1", "A"), item("m:3", "C bis"), item("m:2", "B"))
        val ordered = HeroRotator.order(pool) { it.key }
        assertEquals(listOf("m:3", "m:1", "m:2"), ordered.map { it.key })
        assertEquals("C", ordered.first().title)
    }

    @Test fun rotatorStepsThroughPoolInOrder() {
        val rotator = HeroRotator(listOf(item("a", "A"), item("b", "B"), item("c", "C")), startIndex = 2)
        assertEquals("c", rotator.current?.key)
        assertEquals("a", rotator.upcoming?.key)
        rotator.advance()
        assertEquals("a", rotator.current?.key)
        assertTrue(rotator.canRotate)
    }

    @Test fun rotatorWithSingleItemDoesNotRotate() {
        val rotator = HeroRotator(listOf(item("a", "A")))
        assertFalse(rotator.canRotate)
        assertNull(rotator.upcoming)
        assertNull(HeroRotator(emptyList()).current)
    }

    @Test fun rotationPaused() {
        assertTrue(HeroRotator.shouldRotate(resumed = true, menuOpen = false, homeVisible = true, focusInRows = false))
        assertFalse(HeroRotator.shouldRotate(resumed = false, menuOpen = false, homeVisible = true, focusInRows = false))
        assertFalse(HeroRotator.shouldRotate(resumed = true, menuOpen = true, homeVisible = true, focusInRows = false))
        assertFalse(HeroRotator.shouldRotate(resumed = true, menuOpen = false, homeVisible = false, focusInRows = false))
        assertFalse(HeroRotator.shouldRotate(resumed = true, menuOpen = false, homeVisible = true, focusInRows = true))
    }

    @Test fun followOnFocusOnlyWhenEnteringRows() {
        val x = item("m:1", "A")
        assertEquals(x, HeroRotator.followOnFocus(false, x))
        assertNull(HeroRotator.followOnFocus(true, x))
        assertNull(HeroRotator.followOnFocus<CatalogItem>(false, null))
    }

    @Test fun advanceClearsFollowOnlyOutsideRows() {
        assertTrue(HeroRotator.clearFollowOnAdvance(focusInRows = false))
        assertFalse(HeroRotator.clearFollowOnAdvance(focusInRows = true))
    }

    // --- Rows and keys -----------------------------------------------------------------

    private fun continueItem(mediaKey: String, itemKey: String) = ContinueItem(
        ref = MediaRef(mediaKey = mediaKey, itemKey = itemKey, type = UserMediaType.EPISODE),
        itemKey = itemKey, title = "Show", subtitle = "S1 E3 · Title", imageUrl = null, fraction = 0.4f,
    )

    private val movie = item("m:1", "Alien", 1979)
    private val show = item("s:1", "Dark", 2017, type = MediaType.SHOW)

    @Test fun emptyRowsHidden() {
        val model = HomeModel(emptyList(), listOf(movie), emptyList(), listOf(movie), emptyList())
        assertEquals(listOf(HomeRowKind.MOVIES, HomeRowKind.FAVORITES), HomeLogic.rows(model))
        val all = HomeModel(listOf(continueItem("e:s:1#1:3", "s:1")), listOf(movie), listOf(show), listOf(show), emptyList())
        assertEquals(
            listOf(HomeRowKind.CONTINUE, HomeRowKind.MOVIES, HomeRowKind.SHOWS, HomeRowKind.FAVORITES),
            HomeLogic.rows(all),
        )
    }

    @Test fun cardKeysDistinguishTheRow() {
        assertEquals("mov/m:1", HomeLogic.cardKey(HomeRowKind.MOVIES, "m:1"))
        assertTrue(HomeLogic.cardKey(HomeRowKind.MOVIES, "m:1") != HomeLogic.cardKey(HomeRowKind.FAVORITES, "m:1"))
    }

    @Test fun findsTheCardToRestore() {
        val model = HomeModel(listOf(continueItem("e:s:1#1:3", "s:1")), listOf(movie), listOf(show), listOf(movie), emptyList())
        assertEquals(0 to 0, HomeLogic.locate(model, "cont/s:1"))
        assertEquals(3 to 0, HomeLogic.locate(model, "fav/m:1"))
        assertEquals(1 to 0, HomeLogic.locate(model, "mov/m:1"))
        assertNull(HomeLogic.locate(model, "mov/m:99"))
        assertNull(HomeLogic.locate(model, null))
        // Without Continue watching the row indices shift.
        assertEquals(0 to 0, HomeLogic.locate(model.copy(continueWatching = emptyList()), "mov/m:1"))
    }

    // --- 16:9 tiles in the rows -------------------------------------------------------

    private fun wide(base: CatalogItem) = base.copy(wideArtUrl = "a", logoSmallUrl = "l")

    private fun HomeRow.keys() = items.map { it.key }

    @Test fun oneTileRowPerTypeInEntryOrder() {
        val m1 = wide(item("m:1", "A")); val m2 = item("m:2", "B"); val m3 = wide(item("m:3", "C")); val m4 = item("m:4", "D")
        val s1 = item("s:1", "S", type = MediaType.SHOW); val s2 = wide(item("s:2", "T", type = MediaType.SHOW))
        val model = HomeModel(
            listOf(continueItem("e:s:1#1:3", "s:1")), listOf(m1, m2, m3, m4), listOf(s1, s2), listOf(m2, s2), emptyList(),
        )
        val rows = HomeLogic.layout(model)
        assertEquals(
            listOf(HomeRowKind.CONTINUE, HomeRowKind.MOVIES, HomeRowKind.SHOWS, HomeRowKind.FAVORITES),
            rows.map { it.kind },
        )
        assertEquals(
            listOf(HomeRowStyle.CONTINUE, HomeRowStyle.WIDE, HomeRowStyle.WIDE, HomeRowStyle.WIDE),
            rows.map { it.style },
        )
        // No splitting: all titles, in entry order.
        assertEquals(emptyList<String>(), rows[0].keys())
        assertEquals(listOf("m:1", "m:2", "m:3", "m:4"), rows[1].keys())
        assertEquals(listOf("s:1", "s:2"), rows[2].keys())
        assertEquals(listOf("m:2", "s:2"), rows[3].keys())
        assertEquals(rows.map { it.kind }, HomeLogic.rows(model))
    }

    @Test fun rowIsTilesEvenWithoutBackdropAndLogo() {
        val onlyArt = movie.copy(wideArtUrl = "a")
        val onlyLogo = movie.copy(logoSmallUrl = "l")
        val blankArt = movie.copy(wideArtUrl = " ", logoSmallUrl = "l")
        val blankLogo = movie.copy(wideArtUrl = "a", logoSmallUrl = "")
        for (x in listOf(movie, onlyArt, onlyLogo, blankArt, blankLogo)) {
            val rows = HomeLogic.layout(HomeModel(emptyList(), listOf(x), emptyList(), emptyList(), emptyList()))
            assertEquals(listOf(HomeRow(HomeRowKind.MOVIES, HomeRowStyle.WIDE, listOf(x))), rows)
        }
    }

    @Test fun withoutTilesEverythingIsPosters() {
        val m1 = wide(movie); val m2 = item("m:2", "B")
        val model = HomeModel(listOf(continueItem("e:s:1#1:3", "s:1")), listOf(m1, m2), listOf(show), listOf(m2, m1), emptyList())
        assertEquals(
            listOf(
                HomeRow(HomeRowKind.CONTINUE, HomeRowStyle.CONTINUE, emptyList()),
                HomeRow(HomeRowKind.MOVIES, HomeRowStyle.POSTER, listOf(m1, m2)),
                HomeRow(HomeRowKind.SHOWS, HomeRowStyle.POSTER, listOf(show)),
                HomeRow(HomeRowKind.FAVORITES, HomeRowStyle.POSTER, listOf(m2, m1)),
            ),
            HomeLogic.layout(model, wide = false),
        )
    }

    @Test fun cardKeysOfASingleRow() {
        val m1 = wide(movie); val m2 = item("m:2", "B")
        val model = HomeModel(listOf(continueItem("e:s:1#1:3", "s:1")), listOf(m1, m2), emptyList(), emptyList(), emptyList())
        assertEquals(1 to 0, HomeLogic.locate(model, "mov/m:1"))
        assertEquals(1 to 1, HomeLogic.locate(model, "mov/m:2"))
        val rows = HomeLogic.layout(model)
        assertEquals(listOf("cont/s:1"), HomeLogic.cardKeys(model, rows[0]))
        assertEquals(listOf("mov/m:1", "mov/m:2"), HomeLogic.cardKeys(model, rows[1]))
        assertEquals(HomeRowKind.entries.size, HomeRowKind.entries.map { it.id }.toSet().size)
    }

    // --- Focus to relocate ------------------------------------------------------------

    @Test fun relocateKeepsTheKeyIfPresent() {
        val m1 = wide(movie); val m2 = item("m:2", "B")
        val model = HomeModel(listOf(continueItem("e:s:1#1:3", "s:1")), listOf(m1, m2), emptyList(), emptyList(), emptyList())
        assertEquals("mov/m:1", HomeLogic.relocate(model, "mov/m:1"))
        assertEquals("mov/m:2", HomeLogic.relocate(model, "mov/m:2"))
        assertEquals("cont/s:1", HomeLogic.relocate(model, "cont/s:1"))
    }

    @Test fun relocateFallsBackToTheFirstCard() {
        val model = HomeModel(listOf(continueItem("e:s:1#1:3", "s:1")), listOf(movie), emptyList(), emptyList(), emptyList())
        // Title gone everywhere, key missing or malformed.
        assertEquals("cont/s:1", HomeLogic.relocate(model, "mov/m:99"))
        assertEquals("cont/s:1", HomeLogic.relocate(model, "cont/s:2"))
        assertEquals("cont/s:1", HomeLogic.relocate(model, null))
        assertEquals("cont/s:1", HomeLogic.relocate(model, "no-slash"))
        assertEquals("cont/s:1", HomeLogic.relocate(model, "xyz/m:1"))
        val noContinue = model.copy(continueWatching = emptyList())
        assertEquals("mov/m:1", HomeLogic.relocate(noContinue, "fav/m:1"))
    }

    @Test fun relocateItemKeyContainingSlash() {
        val odd = wide(item("m:a/b", "With slash"))
        val model = HomeModel(emptyList(), listOf(odd, item("m:2", "B")), emptyList(), emptyList(), emptyList())
        assertEquals("mov/m:a/b", HomeLogic.relocate(model, "mov/m:a/b"))
    }

    @Test fun relocateWithoutRows() {
        val empty = HomeModel(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertNull(HomeLogic.relocate(empty, "mov/m:1"))
        assertNull(HomeLogic.relocate(empty, null))
    }

    // --- Hero data row ------------------------------------------------------------

    private fun withMeta(base: CatalogItem, genres: List<String>, runtime: Int? = null, seasons: Int? = null) =
        base.copy(genres = genres, runtimeMin = runtime, seasonCount = seasons)

    @Test fun movieDataRow() {
        val parts = HomeLogic.heroMetaParts(
            withMeta(movie, listOf("Thriller", "Horror"), runtime = 94),
            runtime = { "${it} min" },
            seasons = { "$it seasons" },
        )
        assertEquals(listOf("1979", "Thriller", "94 min"), parts)
    }

    @Test fun showDataRow() {
        val parts = HomeLogic.heroMetaParts(
            withMeta(show, listOf("", "Drama"), seasons = 3),
            runtime = { "$it min" },
            seasons = { "$it seasons" },
        )
        assertEquals(listOf("2017", "Drama", "3 seasons"), parts)
    }

    @Test fun dataRowWithoutMetadata() {
        val bare = item("m:2", "Bare", null)
        assertEquals(emptyList<String>(), HomeLogic.heroMetaParts(bare, { "x" }, { "y" }))
    }

    // --- Compact status line ---------------------------------------------------------

    @Test fun compactStatus() {
        val ok = TmdbAvailability.AVAILABLE
        assertNull(CompactStatus.of(ScanStatus.Idle, ok))
        assertNull(CompactStatus.of(ScanStatus.Done(0, 1, 0), ok))
        assertEquals(CompactStatus.Scanning, CompactStatus.of(ScanStatus.Scanning(3), TmdbAvailability.NO_KEY))
        assertEquals(CompactStatus.Matching(4, 63), CompactStatus.of(ScanStatus.Matching(4, 63), ok))
        SourceProblem.Kind.entries.forEach {
            assertEquals(CompactStatus.Offline(it), CompactStatus.of(ScanStatus.Offline(0, 0, it), ok))
        }
        assertEquals(CompactStatus.Tmdb(TmdbAvailability.INVALID_KEY), CompactStatus.of(ScanStatus.Idle, TmdbAvailability.INVALID_KEY))
    }

    @Test fun whatTheRowsDoWhenContinueWatchingChanges() {
        fun change(
            serverTiles: Boolean = true, untouched: Boolean = false, hasTiles: Boolean = true,
            inRows: Boolean = true, continueFocused: Boolean = false,
        ) = HomeLogic.continueChange(serverTiles, untouched, hasTiles, inRows, continueFocused)
        assertEquals(ContinueChange.NONE, change(serverTiles = false, untouched = true))
        assertEquals(ContinueChange.NONE, change(serverTiles = false, inRows = false))
        assertEquals(ContinueChange.FOCUS_FIRST, change(untouched = true))
        assertEquals(ContinueChange.FOCUS_FIRST, change(untouched = true, continueFocused = true))
        assertEquals(ContinueChange.ROW_TO_START, change(untouched = true, hasTiles = false))
        assertEquals(ContinueChange.COLUMN_AND_ROW_TO_START, change(untouched = true, inRows = false))
        assertEquals(ContinueChange.COLUMN_AND_ROW_TO_START, change(inRows = false))
        assertEquals(ContinueChange.NONE, change(continueFocused = true))
        assertEquals(ContinueChange.ROW_TO_START, change())
    }
}
