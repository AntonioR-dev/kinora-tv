@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat

/** Subtitle text size as a fraction of the view height (Media3 fractional text size). */
enum class SubSize(val fraction: Float) {
    SMALL(0.045f),
    MEDIUM(0.0533f),
    LARGE(0.065f),
    XLARGE(0.080f),
}

enum class SubColor(val argb: Int) {
    WHITE(0xFFFFFFFF.toInt()),
    YELLOW(0xFFFFD60A.toInt()),
}

enum class SubBackground(val argb: Int) {
    NONE(0x00000000),
    TRANSLUCENT(0x99000000.toInt()),
    SOLID(0xFF000000.toInt()),
}

enum class SubEdge { NONE, SHADOW, OUTLINE }

/** Look of the subtitles. The font (Inter SemiBold), the window colour (transparent) and the edge colour (black) are fixed. */
data class SubtitleStyle(
    val size: SubSize = SubSize.MEDIUM,
    val color: SubColor = SubColor.WHITE,
    val background: SubBackground = SubBackground.NONE,
    val edge: SubEdge = SubEdge.SHADOW,
)

/** Ready-made looks; a style matching none of them is "Custom". */
enum class SubPreset(val style: SubtitleStyle) {
    DEFAULT(SubtitleStyle()),
    LARGE(SubtitleStyle(size = SubSize.LARGE)),
    CLASSIC(SubtitleStyle(edge = SubEdge.NONE, background = SubBackground.SOLID)),
    OUTLINE(SubtitleStyle(edge = SubEdge.OUTLINE)),
}

object SubtitleStyles {
    /** The preset equal to [style]; null = Custom. */
    fun resolve(style: SubtitleStyle): SubPreset? = SubPreset.entries.firstOrNull { it.style == style }

    /** Next preset in the cycle (with wrap-around); from Custom (null) it goes to [SubPreset.DEFAULT]. */
    fun nextPreset(current: SubPreset?): SubPreset =
        if (current == null) SubPreset.DEFAULT else next(current)

    /** Next value of an enum, wrapping around. */
    inline fun <reified E : Enum<E>> next(e: E): E {
        val all = enumValues<E>()
        return all[(e.ordinal + 1) % all.size]
    }

    /** Style from saved enum names; null or unknown values fall back to the field default. */
    fun fromStored(size: String?, color: String?, background: String?, edge: String?): SubtitleStyle {
        val d = SubtitleStyle()
        return SubtitleStyle(
            size = parse<SubSize>(size) ?: d.size,
            color = parse<SubColor>(color) ?: d.color,
            background = parse<SubBackground>(background) ?: d.background,
            edge = parse<SubEdge>(edge) ?: d.edge,
        )
    }

    private inline fun <reified E : Enum<E>> parse(name: String?): E? =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } }

    /** CaptionStyleCompat edge type constants (compile-time constants: no Android class is loaded on the JVM). */
    fun edgeTypeOf(edge: SubEdge): Int = when (edge) {
        SubEdge.NONE -> CaptionStyleCompat.EDGE_TYPE_NONE
        SubEdge.OUTLINE -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
        SubEdge.SHADOW -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
    }
}
