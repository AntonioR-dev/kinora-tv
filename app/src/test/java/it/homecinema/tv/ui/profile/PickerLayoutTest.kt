package it.homecinema.tv.ui.profile

import it.homecinema.tv.profile.Profile
import org.junit.Assert.assertEquals
import org.junit.Test

class PickerLayoutTest {
    private fun profiles(n: Int) = List(n) { Profile("p$it", "Name $it", color = "blue", createdMs = 0L) }

    @Test fun `add profile is offered only below eight profiles`() {
        for (n in 0..8) {
            val keys = PickerLayout.items(profiles(n)).map { it.key }
            val add = if (n < 8) listOf("add") else emptyList()
            assertEquals(List(n) { "p$it" } + add + "guest", keys)
        }
    }

    @Test fun `one row up to six items, then two with the larger half first`() {
        val expected = listOf(
            listOf(1), listOf(2), listOf(3), listOf(4), listOf(5), listOf(6),
            listOf(4, 3), listOf(4, 4), listOf(5, 4), listOf(5, 5),
        )
        expected.forEachIndexed { index, rows ->
            assertEquals(rows, PickerLayout.rows(List(index + 1) { it }).map { it.size })
        }
    }

    @Test fun `focus goes to the preferred item, then the last profile, then the first one`() {
        val items = PickerLayout.items(profiles(3))
        assertEquals("add", PickerLayout.initialKey(items, preferred = "add", lastProfileId = "p1"))
        assertEquals("p1", PickerLayout.initialKey(items, preferred = null, lastProfileId = "p1"))
        assertEquals("p0", PickerLayout.initialKey(items, preferred = null, lastProfileId = "gone"))
        assertEquals("add", PickerLayout.initialKey(PickerLayout.items(profiles(0)), null, null))
        assertEquals("p0", PickerLayout.initialKey(PickerLayout.items(profiles(8)), null, null))
    }
}
