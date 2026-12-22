package it.homecinema.tv.source

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceUseTest {
    private val profiles = listOf("default", "p1", "p2")

    @Test
    fun `a profile without a choice reads the default source`() {
        val choices = mapOf("p1" to "b")
        assertEquals(listOf("default", "p2"), profilesUsing("a", profiles, choices::get, defaultId = "a"))
        assertEquals(listOf("p1"), profilesUsing("b", profiles, choices::get, defaultId = "a"))
    }

    @Test
    fun `without a default only the choices count`() {
        val choices = mapOf("p2" to "a")
        assertEquals(listOf("p2"), profilesUsing("a", profiles, choices::get, defaultId = null))
        assertEquals(emptyList<String>(), profilesUsing("b", profiles, choices::get, defaultId = null))
    }
}
