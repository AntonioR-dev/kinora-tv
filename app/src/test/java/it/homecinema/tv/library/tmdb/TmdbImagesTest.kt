package it.homecinema.tv.library.tmdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbImagesTest {
    @Test
    fun sizesPerType() {
        assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", TmdbImages.poster("/p.jpg"))
        assertEquals("https://image.tmdb.org/t/p/w1280/b.jpg", TmdbImages.backdrop("/b.jpg"))
        assertEquals("https://image.tmdb.org/t/p/w300/s.jpg", TmdbImages.still("/s.jpg"))
        assertEquals("https://image.tmdb.org/t/p/w185/f.jpg", TmdbImages.profile("/f.jpg"))
    }

    @Test
    fun newSizesF4F5() {
        assertEquals("https://image.tmdb.org/t/p/original/l.png", TmdbImages.logo("/l.png"))
        assertEquals("https://image.tmdb.org/t/p/w780/p.jpg", TmdbImages.posterLarge("/p.jpg"))
        assertEquals("https://image.tmdb.org/t/p/w780/b.jpg", TmdbImages.backdropMedium("/b.jpg"))
        assertEquals("https://image.tmdb.org/t/p/w300/b.jpg", TmdbImages.backdropSmall("/b.jpg"))
        assertNull(TmdbImages.logo(null))
        assertNull(TmdbImages.posterLarge(""))
        assertNull(TmdbImages.backdropMedium(" "))
        assertNull(TmdbImages.backdropSmall(null))
    }

    @Test
    fun newSizes4KGraphics() {
        assertEquals("https://image.tmdb.org/t/p/w300/l.png", TmdbImages.logoSmall("/l.png"))
        assertEquals("https://image.tmdb.org/t/p/original/s.jpg", TmdbImages.stillLarge("/s.jpg"))
        assertEquals("https://image.tmdb.org/t/p/original/s.jpg", TmdbImages.stillLarge("s.jpg"))
        assertEquals("https://image.tmdb.org/t/p/w500/p.jpg", TmdbImages.posterCrop("/p.jpg"))
        assertNull(TmdbImages.posterCrop(null))
        assertNull(TmdbImages.logoSmall(null))
        assertNull(TmdbImages.logoSmall(" "))
        assertNull(TmdbImages.stillLarge(""))
        assertNull(TmdbImages.stillLarge(null))
    }

    @Test
    fun sizeConstants() {
        assertEquals("w342", TmdbImages.SIZE_POSTER)
        assertEquals("w780", TmdbImages.SIZE_POSTER_LARGE)
        assertEquals("w1280", TmdbImages.SIZE_BACKDROP)
        assertEquals("w780", TmdbImages.SIZE_BACKDROP_MEDIUM)
        assertEquals("w300", TmdbImages.SIZE_BACKDROP_SMALL)
        assertEquals("w300", TmdbImages.SIZE_STILL)
        assertEquals("original", TmdbImages.SIZE_STILL_LARGE)
        assertEquals("w185", TmdbImages.SIZE_PROFILE)
        assertEquals("original", TmdbImages.SIZE_LOGO)
        assertEquals("w300", TmdbImages.SIZE_LOGO_SMALL)
    }

    @Test
    fun searchResultPoster() {
        assertEquals("https://image.tmdb.org/t/p/w92/p.jpg", TmdbImages.posterTiny("/p.jpg"))
        assertNull(TmdbImages.posterTiny(null))
    }

    @Test
    fun nullOrEmptyGiveNull() {
        assertNull(TmdbImages.poster(null))
        assertNull(TmdbImages.backdrop(""))
        assertNull(TmdbImages.still("  "))
        assertNull(TmdbImages.profile(null))
    }

    @Test
    fun pathWithoutSlashIsNormalized() {
        assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", TmdbImages.poster("p.jpg"))
    }
}
