package it.homecinema.tv.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionTest {
    private fun v(tag: String) = requireNotNull(AppVersion.parse(tag)) { tag }

    private fun assertOrder(vararg tags: String) = tags.toList().zipWithNext().forEach { (a, b) ->
        assertTrue("$a < $b", v(a) < v(b))
        assertTrue("$b > $a", v(b) > v(a))
    }

    @Test fun publishedTagsAreInOrder() = assertOrder(
        "v0.1.0-alpha", "v0.1.1-alpha", "v0.2.0-alpha", "v0.3.0-alpha", "v0.4.0-alpha", "v0.5.0-alpha",
        "v0.6.0-beta", "v0.7.0-beta", "v0.8.0-beta", "v0.9.0-beta", "v0.10.0-beta", "v0.11.0-beta",
    )

    @Test fun numbersCompareAsNumbers() = assertOrder("0.9.0", "0.10.0", "0.10.2", "0.10.10", "1.0.0")

    @Test fun stages() = assertOrder("1.0.0-alpha", "1.0.0-beta", "1.0.0-beta.2", "1.0.0-beta10", "1.0.0-rc", "1.0.0")

    @Test fun missingSuffixNumberIsZero() = assertEquals(0, v("1.0.0-beta").compareTo(v("v1.0.0-beta.0")))

    @Test fun textDropsTheV() {
        assertEquals("0.12.0-beta", v("v0.12.0-beta").text)
        assertEquals("0.12.0-beta", v("0.12.0-beta").text)
    }

    @Test fun rejectsAnythingElse() {
        listOf(
            "", "latest", "1.2", "v1.2.3 ", " 1.2.3", "1.2.3-beta-x", "1.2.3-gamma", "1.2.3.4", "V1.2.3", "vv1.2.3",
            "1.2.3\n", "99999999999.0.0", "1.2.3-beta.99999999999", "١.٢.٣",
        ).forEach { assertNull(it, AppVersion.parse(it)) }
        assertNull(AppVersion.parse(null))
    }
}
