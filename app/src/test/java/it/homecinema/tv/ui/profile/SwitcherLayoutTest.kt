package it.homecinema.tv.ui.profile

import it.homecinema.tv.profile.Active
import it.homecinema.tv.profile.Profile
import org.junit.Assert.assertEquals
import org.junit.Test

class SwitcherLayoutTest {
    private fun profiles(n: Int) = (1..n).map { Profile("p$it", "N$it", color = "blue", createdMs = 0L) }

    private fun keys(n: Int) = SwitcherLayout.items(profiles(n)).map { it.key }

    @Test fun `profiles, then the guest, then add`() {
        assertEquals(listOf("p1", "p2", "guest", "add"), keys(2))
    }

    @Test fun `no add at the maximum`() {
        assertEquals("add", keys(7).last())
        assertEquals("guest", keys(8).last())
    }

    @Test fun `three per row and at most three rows`() {
        for (n in 0..8) {
            val rows = SwitcherLayout.rows(SwitcherLayout.items(profiles(n)))
            assert(rows.size <= 3)
            assert(rows.all { it.size <= 3 })
        }
    }

    @Test fun `focus starts on who is using the app`() {
        val items = SwitcherLayout.items(profiles(2))
        assertEquals("p2", SwitcherLayout.initialKey(items, Active.User(profiles(2)[1]).key))
        assertEquals("guest", SwitcherLayout.initialKey(items, Active.Guest.key))
        assertEquals("p1", SwitcherLayout.initialKey(items, "gone"))
    }
}
