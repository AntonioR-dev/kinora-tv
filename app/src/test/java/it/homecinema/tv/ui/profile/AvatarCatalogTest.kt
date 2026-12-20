package it.homecinema.tv.ui.profile

import it.homecinema.tv.profile.ProfileRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AvatarCatalogTest {
    /** Saved in the registry: this list may grow, never change. */
    @Test fun `avatar ids are stable`() {
        assertEquals(
            listOf(
                "popcorn", "clapper", "reel", "cat", "fox", "owl",
                "panda", "penguin", "bear", "robot", "alien", "rocket",
            ),
            AvatarCatalog.IDS,
        )
    }

    @Test fun `every profile color has its own pair`() {
        val pairs = ProfileRules.COLORS.map { AvatarCatalog.colors(it) }
        assertEquals(ProfileRules.COLORS.size, pairs.toSet().size)
        for (id in ProfileRules.COLORS - AvatarCatalog.GUEST_COLOR) {
            assertNotEquals(AvatarCatalog.colors(AvatarCatalog.GUEST_COLOR), AvatarCatalog.colors(id))
        }
    }

    @Test fun `an unknown color falls back to graphite`() {
        assertEquals(AvatarCatalog.colors("graphite"), AvatarCatalog.colors("mauve"))
    }
}
