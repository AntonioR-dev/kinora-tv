package it.homecinema.tv.user.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MediaKeysTest {
    @Test
    fun `movie uses the library key`() {
        assertEquals("m:tmdb:603", MediaKeys.movie("m:tmdb:603"))
    }

    @Test
    fun `numbered episode`() {
        assertEquals("e:s:tmdb:1399#1:3", MediaKeys.episode("s:tmdb:1399", 1, 3, "Serie/GoT/S01E03.mkv"))
    }

    @Test
    fun `numbered season 0`() {
        assertEquals("e:s:doctor who#0:2", MediaKeys.episode("s:doctor who", 0, 2, "x.mkv"))
    }

    @Test
    fun `episode without number uses sha1 of the lowercase path`() {
        // Expected value computed outside the code:
        // printf '%s' 'movies/series/doctor who/season 2/doctor who - christmas special.mkv' | shasum
        val path = "Movies/Series/Doctor Who/Season 2/Doctor Who - Christmas Special.mkv"
        assertEquals("e:s:doctor who#2:f0fb1f798", MediaKeys.episode("s:doctor who", 2, null, path))
    }

    @Test
    fun `path with accented letters in UTF-8`() {
        // printf '%s' 'series/café/s00/extra é.mp4' | shasum
        assertEquals("e:s:x#0:f97f318a7", MediaKeys.episode("s:x", 0, null, "Series/Café/S00/Extra É.mp4"))
    }

    @Test
    fun `upper and lower case give the same key, different paths do not`() {
        val a = MediaKeys.episode("s:x", 1, null, "A/B/Extra.mkv")
        val b = MediaKeys.episode("s:x", 1, null, "a/b/extra.MKV")
        val c = MediaKeys.episode("s:x", 1, null, "a/b/extra2.mkv")
        assertEquals(a, b)
        assertNotEquals(a, c)
    }
}
