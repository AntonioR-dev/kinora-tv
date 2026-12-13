package it.homecinema.tv.ui.home

import kotlin.math.abs

/**
 * Pure arithmetic behind Up/Down between Home rows (Apple TV style): the card of the destination row whose
 * horizontal centre is closest to the centre of the card we come from, using each row's own scroll.
 * Tested in `RowFocusTest`.
 */
object RowFocus {

    /** Card [index] of a row, with its horizontal [centerX] and [width] in px from the row's left edge. */
    data class RowItemCenter(val index: Int, val centerX: Float, val width: Float)

    /**
     * Index of the card to focus: the one that contains [originCenterX] (a card directly above/below wins),
     * otherwise the one with the nearest centre (ties go to the lower index). Cards whose centre is outside
     * [viewportStart]..[viewportEnd] are ignored unless none is inside. Null if [items] is empty.
     */
    fun nearestIndexByCenter(
        originCenterX: Float,
        items: List<RowItemCenter>,
        viewportStart: Float = Float.NEGATIVE_INFINITY,
        viewportEnd: Float = Float.POSITIVE_INFINITY,
    ): Int? {
        if (items.isEmpty()) return null
        val pool = items.filter { it.centerX in viewportStart..viewportEnd }.ifEmpty { items }
        pool.firstOrNull { originCenterX >= it.centerX - it.width / 2 && originCenterX <= it.centerX + it.width / 2 }
            ?.let { return it.index }
        return pool.minWithOrNull(compareBy({ abs(it.centerX - originCenterX) }, { it.index }))?.index
    }

    /** Centres of [count] equally wide cards of a row scrolled to [firstIndex] + [firstOffsetPx]. */
    fun rowItemCenters(
        count: Int,
        firstIndex: Int,
        firstOffsetPx: Int,
        itemPx: Float,
        gapPx: Float,
        startPadPx: Float,
    ): List<RowItemCenter> = List(count) { i ->
        RowItemCenter(i, startPadPx + (i - firstIndex) * (itemPx + gapPx) - firstOffsetPx + itemPx / 2f, itemPx)
    }

    /**
     * Scroll needed to bring an element into view with the least movement: 0 if it is fully visible.
     * The visible window is [pad], `container - pad`; an element larger than it aligns its leading edge to [pad].
     */
    fun minimalScroll(offset: Float, size: Float, container: Float, pad: Float = 0f): Float = when {
        offset >= pad && offset + size <= container - pad -> 0f
        offset < pad || size > container - 2 * pad -> offset - pad
        else -> offset + size - (container - pad)
    }
}
