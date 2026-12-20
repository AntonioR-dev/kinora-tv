package it.homecinema.tv.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRulesTest {
    private fun profile(id: String, name: String = id, color: String = "blue") =
        Profile(id, name, color = color, createdMs = 0L)

    private fun add(file: ProfilesFile, name: String) = ProfileRules.add(file, name, null, "blue", 1L)

    @Test fun `name validation`() {
        val others = listOf(profile("default", "Anna"), profile("p1", "Élodie"))
        assertEquals(NameError.EMPTY, ProfileRules.validateName("   ", others))
        assertEquals(NameError.TOO_LONG, ProfileRules.validateName("a".repeat(21), others))
        assertNull(ProfileRules.validateName("  ${"a".repeat(20)}  ", others))
        assertEquals(NameError.TAKEN, ProfileRules.validateName(" anna ", others))
        assertEquals(NameError.TAKEN, ProfileRules.validateName("éLODIE", others))
        assertNull(ProfileRules.validateName("Zoë", others))
        assertNull(ProfileRules.validateName("Anna", others, ownId = "default"))
    }

    @Test fun `up to 8 profiles`() {
        fun file(n: Int) = ProfilesFile(profiles = List(n) { profile("p$it") })
        assertTrue(ProfileRules.canAdd(file(7)))
        assertFalse(ProfileRules.canAdd(file(8)))
    }

    @Test fun `ids are default then p1 p2`() {
        val (first, a) = add(ProfilesFile(), " A ")
        val (second, b) = add(first, "B")
        val (third, c) = add(second, "C")
        assertEquals(listOf("default", "p1", "p2"), listOf(a.id, b.id, c.id))
        assertEquals("A", a.name)
        assertTrue(third.legacyClaimed)
        assertEquals(3, third.nextId)
    }

    @Test fun `default and deleted ids are never issued again`() {
        val (first, _) = add(ProfilesFile(), "A")
        val (second, _) = add(first, "B")
        val (_, next) = add(second.copy(profiles = emptyList()), "C")
        assertEquals("p2", next.id)
    }

    @Test fun `default color is the first unused one`() {
        assertEquals("blue", ProfileRules.defaultColor(emptyList()))
        assertEquals("green", ProfileRules.defaultColor(listOf(profile("a", color = "blue"), profile("b", color = "orange"))))
        assertEquals("blue", ProfileRules.defaultColor(ProfileRules.COLORS.map { profile(it, color = it) }))
    }

    @Test fun `the initial is the first visible character, uppercased`() {
        fun initial(name: String) = ProfileRules.initial(name, java.util.Locale.ITALY)
        assertEquals("A", initial("  anna"))
        assertEquals("É", initial("élodie"))
        assertEquals("E\u0301", initial("e\u0301lodie"))
        assertEquals("\uD83D\uDC4D\uD83C\uDFFD", initial("\uD83D\uDC4D\uD83C\uDFFDx"))
        assertEquals("\uD83C\uDDEE\uD83C\uDDF9", initial("\uD83C\uDDEE\uD83C\uDDF9 casa"))
        assertEquals("ß", initial("ßa"))
        assertEquals("", initial("   "))
    }

    @Test fun `the legacy data is alive until the profile that claimed it is gone`() {
        val anna = Profile("default", "Anna", color = "blue", createdMs = 0L)
        assertTrue(ProfileRules.legacyDataAlive(ProfilesFile())) // upgrade, or a guest before the first profile
        assertTrue(ProfileRules.legacyDataAlive(ProfilesFile(profiles = listOf(anna), legacyClaimed = true)))
        assertFalse(ProfileRules.legacyDataAlive(ProfilesFile(legacyClaimed = true)))
    }
}
