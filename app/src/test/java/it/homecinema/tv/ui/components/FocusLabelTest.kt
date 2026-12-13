package it.homecinema.tv.ui.components

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FocusLabelTest {
    @Test
    fun xIsCentredOnTheAnchor() {
        assertEquals(450, focusLabelX(anchorLeft = 500, anchorWidth = 100, labelWidth = 200, containerWidth = 1920, safe = 48))
    }

    @Test
    fun xIsClampedAtTheStart() {
        assertEquals(48, focusLabelX(anchorLeft = 10, anchorWidth = 40, labelWidth = 200, containerWidth = 1920, safe = 48))
    }

    @Test
    fun xIsClampedAtTheEnd() {
        // "..." button near the right edge: the label ends exactly at the safe margin.
        assertEquals(1920 - 48 - 200, focusLabelX(anchorLeft = 1850, anchorWidth = 48, labelWidth = 200, containerWidth = 1920, safe = 48))
    }

    @Test
    fun wideLabelIsPinnedToTheSafeMargin() {
        assertEquals(48, focusLabelX(anchorLeft = 500, anchorWidth = 48, labelWidth = 2000, containerWidth = 1920, safe = 48))
    }

    @Test
    fun yBelowAndAbove() {
        assertEquals(100 + 48 + 8, focusLabelY(anchorTop = 100, anchorHeight = 48, labelHeight = 30, gap = 8, placement = LabelPlacement.Below))
        assertEquals(100 - 8 - 30, focusLabelY(anchorTop = 100, anchorHeight = 48, labelHeight = 30, gap = 8, placement = LabelPlacement.Above))
    }

    @Test
    fun staleOwnerCannotHideTheNewOne() {
        val labels = FocusLabels()
        val old = Any()
        val new = Any()
        labels.show(old, "a", Rect.Zero, LabelPlacement.Below)
        labels.show(new, "b", Rect.Zero, LabelPlacement.Below)
        labels.hide(old)
        assertSame(new, labels.current?.owner)
    }

    @Test
    fun currentOwnerHides() {
        val labels = FocusLabels()
        val owner = Any()
        labels.show(owner, "a", Rect.Zero, LabelPlacement.Above)
        assertNotNull(labels.current)
        labels.hide(owner)
        assertNull(labels.current)
    }

    @Test
    fun updateChangesTextOnlyForTheCurrentOwner() {
        val labels = FocusLabels()
        val owner = Any()
        labels.show(owner, "a", Rect.Zero, LabelPlacement.Below)
        labels.update(Any(), "x", Rect.Zero)
        assertEquals("a", labels.current?.text)
        labels.update(owner, "b", Rect(1f, 2f, 3f, 4f))
        assertEquals("b", labels.current?.text)
        assertEquals(LabelPlacement.Below, labels.current?.placement)
    }

    @Test
    fun identicalUpdateKeepsTheStoredInstance() {
        val labels = FocusLabels()
        val owner = Any()
        val bounds = Rect(1f, 2f, 3f, 4f)
        labels.show(owner, "a", bounds, LabelPlacement.Below)
        val before = labels.current
        labels.update(owner, "a", Rect(1f, 2f, 3f, 4f))
        assertSame(before, labels.current)
        labels.update(owner, "a", Rect(1f, 2f, 3f, 5f))
        assertNotSame(before, labels.current)
    }

    @Test
    fun labelVisibleOnlyForTheOwnerThatWaited() {
        val a = Any()
        val b = Any()
        assertTrue(labelVisible(a, a))
        assertFalse(labelVisible(b, a))
        assertFalse(labelVisible(a, null))
        assertFalse(labelVisible(null, a))
        assertFalse(labelVisible(null, null))
    }

    @Test
    fun renderedRequestIsLiveWhenVisibleElseLast() {
        val labels = FocusLabels()
        val a = Any()
        labels.show(a, "a", Rect.Zero, LabelPlacement.Below)
        val reqA = labels.current
        val b = Any()
        labels.show(b, "b", Rect.Zero, LabelPlacement.Below)
        val reqB = labels.current
        assertSame(reqA, labelToRender(reqB, a, reqA))
        assertSame(reqB, labelToRender(reqB, b, reqA))
        assertSame(reqA, labelToRender(null, b, reqA))
    }
}
