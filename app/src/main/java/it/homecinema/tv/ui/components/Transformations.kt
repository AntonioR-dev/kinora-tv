package it.homecinema.tv.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import coil3.size.Size
import coil3.transform.Transformation

/** Maximum side, in pixels, on which the blur runs (larger bitmaps are scaled down first). */
private const val BLUR_MAX_WIDTH = 160
private const val BLUR_MAX_HEIGHT = 90

/**
 * Stack blur on a small bitmap (§1 of the plan: `w300` decoded at 160x90).
 * If Coil delivers a larger bitmap it is scaled down first, so the cost stays < 5 ms.
 * The result ends up in Coil's in-memory cache: it is computed once per image.
 */
class SmallBlurTransformation(private val radius: Int = 8) : Transformation() {

    override val cacheKey: String = "SmallBlur(r=$radius,${BLUR_MAX_WIDTH}x$BLUR_MAX_HEIGHT)"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val src = input.softwareCopy()
        val scale = minOf(1f, BLUR_MAX_WIDTH.toFloat() / src.width, BLUR_MAX_HEIGHT.toFloat() / src.height)
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val small = if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        ImageMath.stackBlur(pixels, w, h, radius)
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }
}

/**
 * Title logos: if the average luminance of the opaque pixels is < 0.25 the logo would vanish on the black
 * scrim, so it is tinted white while keeping the alpha. Otherwise it is returned as is.
 */
internal class DarkLogoTintTransformation : Transformation() {

    override val cacheKey: String = "DarkLogoTint(${ImageMath.DARK_LOGO_THRESHOLD})"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val src = input.softwareCopy()
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        if (!ImageMath.isDarkLogo(pixels)) return src
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        return out
    }
}

/** Coil disables hardware bitmaps when there are transformations; we copy anyway to be safe. */
private fun Bitmap.softwareCopy(): Bitmap =
    if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
