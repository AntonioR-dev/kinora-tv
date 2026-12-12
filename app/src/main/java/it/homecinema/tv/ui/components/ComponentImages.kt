package it.homecinema.tv.ui.components

import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Precision
import coil3.size.Scale

/** Crossfade of the 16:9 tiles in the tiles view. */
private const val WIDE_ART_CROSSFADE_MS = 150

/**
 * Coil requests of the components, with the sizes from §4 of the plan. Whoever preloads (e.g. the
 * Home rotator) must use these same functions: the in-memory cache key
 * depends on size and transformations, and only this way does the display find it already ready.
 */
object ComponentImages {

    /** Sharp `w1280` backdrop at 1280x720, without Coil's crossfade (the fade is our own). */
    fun backdrop(context: PlatformContext, url: String): ImageRequest =
        ImageRequest.Builder(context)
            .data(url)
            .size(1280, 720)
            .crossfade(false)
            .build()

    /** Blurred backdrop: `w300` scaled down to exactly 160x90 and blurred. */
    fun softBackdrop(context: PlatformContext, url: String): ImageRequest =
        ImageRequest.Builder(context)
            .data(url)
            .size(160, 90)
            .precision(Precision.EXACT)
            .transformations(SmallBlurTransformation())
            .crossfade(false)
            .build()

    /** Title logo (`original`) within 840x280 (box ≤420x140 dp), tinted white if too dark. */
    fun logo(context: PlatformContext, url: String): ImageRequest =
        ImageRequest.Builder(context)
            .data(url)
            .size(840, 280)
            .transformations(DarkLogoTintTransformation())
            .crossfade(false)
            .build()

    /** Small logo (`w300`) of the 16:9 tile within 240x84 (≤119x42 dp), with the same tint as [logo]. */
    fun logoSmall(context: PlatformContext, url: String): ImageRequest =
        ImageRequest.Builder(context)
            .data(url)
            .size(240, 84)
            .transformations(DarkLogoTintTransformation())
            .crossfade(false)
            .build()

    /** Backdrop without text (`w780`) of the 16:9 tile at 396x222 (198x111 dp), 150 ms crossfade. */
    fun wideArt(context: PlatformContext, url: String): ImageRequest =
        ImageRequest.Builder(context)
            .data(url)
            .size(396, 222)
            .crossfade(WIDE_ART_CROSSFADE_MS)
            .build()

    /**
     * `w500` poster cropped into the 16:9 tile (396x222 px): with [Scale.FILL] it is decoded
     * at about 396x594 and the crop happens at draw time (an exception to the "tile × 2" rule).
     */
    fun posterCrop(context: PlatformContext, url: String): ImageRequest =
        ImageRequest.Builder(context)
            .data(url)
            .size(396, 222)
            .scale(Scale.FILL)
            .crossfade(WIDE_ART_CROSSFADE_MS)
            .build()

    /** Downloads and decodes into the in-memory cache; true on success. Used to preload the next backdrop. */
    suspend fun preload(context: PlatformContext, request: ImageRequest): Boolean =
        SingletonImageLoader.get(context).execute(request) is SuccessResult
}
