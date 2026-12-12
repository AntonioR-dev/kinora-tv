package it.homecinema.tv.library.tmdb

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbCredentialTest {
    @Test
    fun emptyOrBlankGiveNull() {
        assertNull(TmdbCredential.from(null))
        assertNull(TmdbCredential.from(""))
        assertNull(TmdbCredential.from("   \t "))
    }

    @Test
    fun toStringDoesNotExpose() {
        val c = TmdbCredential.from("  abc123SECRET  ")!!
        assertEquals("TmdbCredential(***)", c.toString())
        assertFalse("$c".contains("SECRET"))
    }

    @Test
    fun v4TokenIsBearer() {
        val c = TmdbCredential.from("eyJhbGciOi.SECRET.sig")!!
        assertTrue(c.isBearer)
        assertEquals(mapOf("Authorization" to "Bearer eyJhbGciOi.SECRET.sig"), c.headers())
        val url = "https://api.themoviedb.org/3/movie/1".toHttpUrl()
        assertEquals(url, c.applyTo(url))
    }

    @Test
    fun v3KeyGoesInTheQuery() {
        val c = TmdbCredential.from(" 0123abcd ")!!
        assertFalse(c.isBearer)
        assertTrue(c.headers().isEmpty())
        val url = c.applyTo("https://api.themoviedb.org/3/movie/1?language=it-IT".toHttpUrl())
        assertEquals("0123abcd", url.queryParameter("api_key"))
        assertEquals("it-IT", url.queryParameter("language"))
    }
}
