package it.homecinema.tv.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import it.homecinema.tv.ui.catalog.CatalogItem

/**
 * Home backdrop rotator (docs/METADATA_PLAN.md §1.1): steps through [pool] in the order received, one item every
 * [intervalMs] with a crossfade of [fadeMs]. The pool arrives already chosen and shuffled with the day's seed
 * by `CatalogMapper.home` (items with a logo first): it is NOT reshuffled here, to keep that priority.
 * The only state is [index] (saved by [rememberHeroRotator]); timing and pausing are handled by the Home.
 */
class HeroRotator(
    pool: List<CatalogItem>,
    val intervalMs: Long = DEFAULT_INTERVAL_MS,
    val fadeMs: Int = DEFAULT_FADE_MS,
    startIndex: Int = 0,
) {
    val items: List<CatalogItem> = order(pool) { it.key }

    var index: Int by mutableIntStateOf(clampIndex(startIndex, items.size))
        private set

    val current: CatalogItem? get() = items.getOrNull(index)

    /** The next one to preload; null if there is no rotation (0 or 1 items). */
    val upcoming: CatalogItem?
        get() = if (items.size < 2) null else items.getOrNull(next(index, items.size))

    val canRotate: Boolean get() = items.size >= 2

    fun advance() {
        index = next(index, items.size)
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 9_000L
        const val DEFAULT_FADE_MS = 800

        /** The next backdrop (backdrop + logo) is preloaded 2 s before the change. */
        const val PRELOAD_LEAD_MS = 2_000L

        /** When focus rests on a card for 400 ms the backdrop follows it, with a 400 ms crossfade. */
        const val FOLLOW_DELAY_MS = 400L
        const val FOLLOW_FADE_MS = 400

        private const val DAY_MS = 86_400_000L

        /** Next index, wrapping around to the start; 0 if the pool is empty. */
        fun next(index: Int, size: Int): Int = if (size <= 0) 0 else (index + 1).mod(size)

        /** Saved index brought back within bounds (the pool may shrink after a refresh). */
        fun clampIndex(index: Int, size: Int): Int = if (size <= 0) 0 else index.mod(size)

        /** Wait before preloading: the interval minus the lead time, never negative. */
        fun waitBeforePreload(intervalMs: Long): Long = (intervalMs - PRELOAD_LEAD_MS).coerceAtLeast(0L)

        /** Wait between preloading and the change: the lead time, or the whole interval if shorter. */
        fun preloadLead(intervalMs: Long): Long = minOf(PRELOAD_LEAD_MS, intervalMs.coerceAtLeast(0L))

        /** Day seed (UTC) with which `CatalogMapper` shuffles the random part of the pool. */
        fun daySeed(nowMs: Long): Long = Math.floorDiv(nowMs, DAY_MS)

        /** Rotation order: the one received, without duplicates (the first occurrence wins). */
        fun <T> order(pool: List<T>, keyOf: (T) -> String): List<T> = pool.distinctBy(keyOf)

        /**
         * Rotation runs only with the screen in the foreground, the menu closed, the HOME section
         * visible and focus outside the rows (inside the rows the backdrop follows the card).
         */
        fun shouldRotate(resumed: Boolean, menuOpen: Boolean, homeVisible: Boolean, focusInRows: Boolean): Boolean =
            resumed && !menuOpen && homeVisible && !focusInRows

        /**
         * Item the hero follows right away when a card is focused: only on entry into the rows
         * ([wasInRows] false), so the hero never shows a title other than the focused one.
         * Between cards (already in the rows) null is returned and the [FOLLOW_DELAY_MS] wait applies.
         */
        fun <T> followOnFocus(wasInRows: Boolean, item: T?): T? = if (wasInRows) null else item

        /** The rotation's advance resets the followed item only when focus is outside the rows. */
        fun clearFollowOnAdvance(focusInRows: Boolean): Boolean = !focusInRows
    }
}

/**
 * Rotator remembered for [pool]; the index is saved with `rememberSaveable` and survives returning
 * from a detail screen. A different pool (refreshed library) restarts from the saved index, brought back within bounds.
 */
@Composable
fun rememberHeroRotator(
    pool: List<CatalogItem>,
    intervalMs: Long = HeroRotator.DEFAULT_INTERVAL_MS,
    fadeMs: Int = HeroRotator.DEFAULT_FADE_MS,
): HeroRotator {
    var savedIndex by rememberSaveable { mutableIntStateOf(0) }
    val rotator = remember(pool, intervalMs, fadeMs) {
        HeroRotator(pool, intervalMs, fadeMs, startIndex = savedIndex)
    }
    LaunchedEffect(rotator) {
        snapshotFlow { rotator.index }.collect { savedIndex = it }
    }
    return rotator
}
