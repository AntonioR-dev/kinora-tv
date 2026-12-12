package it.homecinema.tv.ui.components

/**
 * Pixel computations without Android dependencies (testable on the JVM).
 * Pixels are ARGB integers like those of `Bitmap.getPixels`.
 */
internal object ImageMath {

    /** Pixels with alpha at or above this value count as "opaque" for the logo luminance. */
    const val OPAQUE_ALPHA = 128

    /** Below this average luminance the logo is too dark for a backdrop veiled with black. */
    const val DARK_LOGO_THRESHOLD = 0.25f

    /**
     * Average luminance (0..1) of the pixels with alpha >= [OPAQUE_ALPHA], Rec. 709 coefficients
     * applied to the sRGB values as they are (without linearizing: enough to tell dark logos apart).
     * `null` if no pixel is opaque.
     */
    fun averageOpaqueLuminance(pixels: IntArray): Float? {
        var sum = 0.0
        var count = 0
        for (p in pixels) {
            if ((p ushr 24) < OPAQUE_ALPHA) continue
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
            count++
        }
        return if (count == 0) null else (sum / (count * 255.0)).toFloat()
    }

    /** True if the logo must be tinted white: average luminance of the opaque pixels < [DARK_LOGO_THRESHOLD]. */
    fun isDarkLogo(pixels: IntArray): Boolean {
        val lum = averageOpaqueLuminance(pixels) ?: return false
        return lum < DARK_LOGO_THRESHOLD
    }

    /**
     * "Stack blur" in place, on all four channels.
     * Cost proportional to `w * h`, independent of the radius: on 160x90 it takes a few milliseconds.
     */
    fun stackBlur(pixels: IntArray, w: Int, h: Int, radius: Int) {
        require(pixels.size >= w * h) { "pixels array too short" }
        if (radius < 1 || w < 1 || h < 1) return
        val div = radius * 2 + 1
        val divSum = (radius + 1) * (radius + 1)
        val tmp = IntArray(w * h)
        val stack = IntArray(div)
        // Horizontal pass: pixels -> tmp; vertical: tmp -> pixels.
        for (y in 0 until h) {
            blurLine(pixels, tmp, y * w, 1, w, radius, stack, divSum)
        }
        for (x in 0 until w) {
            blurLine(tmp, pixels, x, w, h, radius, stack, divSum)
        }
    }

    /**
     * One row or column: [len] pixels starting at [start] with stride [step].
     * Triangular weights 1..r+1..1 (Klingemann's stack blur), repeated edges.
     */
    private fun blurLine(
        src: IntArray,
        dst: IntArray,
        start: Int,
        step: Int,
        len: Int,
        radius: Int,
        stack: IntArray,
        divSum: Int,
    ) {
        val div = radius * 2 + 1
        var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0
        var inA = 0; var inR = 0; var inG = 0; var inB = 0
        var outA = 0; var outR = 0; var outG = 0; var outB = 0
        fun px(i: Int): Int = src[start + i.coerceIn(0, len - 1) * step]
        // Initial fill of the stack: positions -r..r around pixel 0.
        for (i in -radius..radius) {
            val p = px(i)
            stack[i + radius] = p
            val weight = radius + 1 - kotlin.math.abs(i)
            val a = p ushr 24; val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
            sumA += a * weight; sumR += r * weight; sumG += g * weight; sumB += b * weight
            if (i > 0) {
                inA += a; inR += r; inG += g; inB += b
            } else {
                outA += a; outR += r; outG += g; outB += b
            }
        }
        var sp = radius
        for (x in 0 until len) {
            dst[start + x * step] = ((sumA / divSum) shl 24) or ((sumR / divSum) shl 16) or
                ((sumG / divSum) shl 8) or (sumB / divSum)
            sumA -= outA; sumR -= outR; sumG -= outG; sumB -= outB
            // The oldest pixel (x - r) leaves the stack, x + r + 1 enters.
            val outIdx = (sp + radius + 1) % div
            val old = stack[outIdx]
            outA -= old ushr 24; outR -= (old shr 16) and 0xFF; outG -= (old shr 8) and 0xFF; outB -= old and 0xFF
            val p = px(x + radius + 1)
            stack[outIdx] = p
            val a = p ushr 24; val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
            inA += a; inR += r; inG += g; inB += b
            sumA += inA; sumR += inR; sumG += inG; sumB += inB
            sp = (sp + 1) % div
            val mid = stack[sp]
            val ma = mid ushr 24; val mr = (mid shr 16) and 0xFF; val mg = (mid shr 8) and 0xFF; val mb = mid and 0xFF
            outA += ma; outR += mr; outG += mg; outB += mb
            inA -= ma; inR -= mr; inG -= mg; inB -= mb
        }
    }
}
