package it.homecinema.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageMathTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a shl 24) or (r shl 16) or (g shl 8) or b

    private fun filled(n: Int, color: Int) = IntArray(n) { color }

    @Test
    fun `opaque black logo gets tinted`() {
        val pixels = filled(100, argb(255, 0, 0, 0))
        assertEquals(0f, ImageMath.averageOpaqueLuminance(pixels)!!, 1e-6f)
        assertTrue(ImageMath.isDarkLogo(pixels))
    }

    @Test
    fun `white logo is not tinted`() {
        val pixels = filled(100, argb(255, 255, 255, 255))
        assertEquals(1f, ImageMath.averageOpaqueLuminance(pixels)!!, 1e-6f)
        assertFalse(ImageMath.isDarkLogo(pixels))
    }

    @Test
    fun `transparent black pixels are ignored`() {
        // White logo on a transparent black background (typical PNG case): the average stays 1.
        val pixels = IntArray(100) { i -> if (i < 10) argb(255, 255, 255, 255) else argb(0, 0, 0, 0) }
        assertEquals(1f, ImageMath.averageOpaqueLuminance(pixels)!!, 1e-6f)
        assertFalse(ImageMath.isDarkLogo(pixels))
    }

    @Test
    fun `alpha at the boundary - 127 excluded and 128 included`() {
        val pixels = intArrayOf(argb(127, 0, 0, 0), argb(128, 255, 255, 255))
        assertEquals(1f, ImageMath.averageOpaqueLuminance(pixels)!!, 1e-6f)
    }

    @Test
    fun `no opaque pixel means no tint`() {
        val pixels = filled(50, argb(10, 0, 0, 0))
        assertNull(ImageMath.averageOpaqueLuminance(pixels))
        assertFalse(ImageMath.isDarkLogo(pixels))
        assertFalse(ImageMath.isDarkLogo(IntArray(0)))
    }

    @Test
    fun `quarter threshold on gray`() {
        // Gray 63 → 63/255 = 0.247 (dark); gray 64 → 0.251 (not dark).
        assertTrue(ImageMath.isDarkLogo(filled(10, argb(255, 63, 63, 63))))
        assertFalse(ImageMath.isDarkLogo(filled(10, argb(255, 64, 64, 64))))
    }

    @Test
    fun `luminance uses the Rec 709 weights`() {
        // Pure red: 0.2126 (dark); pure green: 0.7152.
        assertEquals(0.2126f, ImageMath.averageOpaqueLuminance(filled(4, argb(255, 255, 0, 0)))!!, 1e-4f)
        assertEquals(0.7152f, ImageMath.averageOpaqueLuminance(filled(4, argb(255, 0, 255, 0)))!!, 1e-4f)
        assertTrue(ImageMath.isDarkLogo(filled(4, argb(255, 255, 0, 0))))
    }

    @Test
    fun `blurring a uniform image leaves it unchanged`() {
        val color = argb(255, 40, 120, 200)
        val pixels = filled(160 * 90, color)
        ImageMath.stackBlur(pixels, 160, 90, 8)
        assertTrue(pixels.all { it == color })
    }

    @Test
    fun `blur spreads a point symmetrically`() {
        val w = 31
        val h = 31
        val pixels = filled(w * h, argb(255, 0, 0, 0))
        pixels[15 * w + 15] = argb(255, 255, 255, 255)
        ImageMath.stackBlur(pixels, w, h, 3)
        fun red(x: Int, y: Int) = (pixels[y * w + x] shr 16) and 0xFF
        val center = red(15, 15)
        assertTrue(center in 1 until 255)
        assertEquals(red(14, 15), red(16, 15))
        assertEquals(red(15, 14), red(15, 16))
        assertTrue(red(14, 15) <= center)
        assertEquals(0, red(15 + 4, 15)) // outside the radius
        assertEquals(0xFF, pixels[0] ushr 24) // alpha unchanged
    }

    @Test
    fun `zero radius changes nothing`() {
        val pixels = IntArray(12) { it * 1000 }
        val copy = pixels.copyOf()
        ImageMath.stackBlur(pixels, 4, 3, 0)
        assertTrue(pixels.contentEquals(copy))
    }
}
