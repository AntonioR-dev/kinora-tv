package it.homecinema.tv.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HiddenTitlesLogicTest {
    private val update = 0
    private val source = 1
    private val hidden = 5

    @Test
    fun `after showing a title the focus stays in its place, or on the last one`() {
        assertEquals(1, focusAfterRestore(1, 3))
        assertEquals(1, focusAfterRestore(2, 2))
        assertNull(focusAfterRestore(0, 0))
    }

    @Test
    fun `back in Settings the focus never goes to a disabled row`() {
        assertEquals(hidden, libraryFocusRow(hidden, hasSource = true, hiddenCount = 2))
        assertEquals(update, libraryFocusRow(hidden, hasSource = true, hiddenCount = 0))
        assertEquals(source, libraryFocusRow(hidden, hasSource = false, hiddenCount = 0))
        assertEquals(source, libraryFocusRow(update, hasSource = false, hiddenCount = 3))
    }
}
