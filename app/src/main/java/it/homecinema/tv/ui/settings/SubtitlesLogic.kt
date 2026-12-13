package it.homecinema.tv.ui.settings

import androidx.annotation.StringRes
import it.homecinema.tv.R
import it.homecinema.tv.ui.player.SubBackground
import it.homecinema.tv.ui.player.SubColor
import it.homecinema.tv.ui.player.SubEdge
import it.homecinema.tv.ui.player.SubPreset
import it.homecinema.tv.ui.player.SubSize
import it.homecinema.tv.ui.player.SubtitleStyle
import it.homecinema.tv.ui.player.SubtitleStyles

/** Pure helpers of the Settings > Subtitles screen: label of each value and what OK does on each row. */
object SubtitlesLogic {
    /** Value shown on the Style row: the matching preset's name, or "Custom". */
    @StringRes
    fun styleLabel(style: SubtitleStyle): Int = when (SubtitleStyles.resolve(style)) {
        SubPreset.DEFAULT -> R.string.settings_sub_style_default
        SubPreset.LARGE -> R.string.settings_sub_style_large
        SubPreset.CLASSIC -> R.string.settings_sub_style_classic
        SubPreset.OUTLINE -> R.string.settings_sub_style_outline
        null -> R.string.settings_sub_style_custom
    }

    @StringRes
    fun sizeLabel(v: SubSize): Int = when (v) {
        SubSize.SMALL -> R.string.settings_sub_size_small
        SubSize.MEDIUM -> R.string.settings_sub_size_medium
        SubSize.LARGE -> R.string.settings_sub_size_large
        SubSize.XLARGE -> R.string.settings_sub_size_xlarge
    }

    @StringRes
    fun colorLabel(v: SubColor): Int = when (v) {
        SubColor.WHITE -> R.string.settings_sub_color_white
        SubColor.YELLOW -> R.string.settings_sub_color_yellow
    }

    @StringRes
    fun backgroundLabel(v: SubBackground): Int = when (v) {
        SubBackground.NONE -> R.string.settings_sub_bg_none
        SubBackground.TRANSLUCENT -> R.string.settings_sub_bg_translucent
        SubBackground.SOLID -> R.string.settings_sub_bg_solid
    }

    @StringRes
    fun edgeLabel(v: SubEdge): Int = when (v) {
        SubEdge.NONE -> R.string.settings_sub_edge_none
        SubEdge.SHADOW -> R.string.settings_sub_edge_shadow
        SubEdge.OUTLINE -> R.string.settings_sub_edge_outline
    }

    /** OK on Style: next preset (Custom goes to Default); overwrites all four fields. */
    fun cycleStyle(s: SubtitleStyle): SubtitleStyle = SubtitleStyles.nextPreset(SubtitleStyles.resolve(s)).style

    fun cycleSize(s: SubtitleStyle) = s.copy(size = SubtitleStyles.next(s.size))
    fun cycleColor(s: SubtitleStyle) = s.copy(color = SubtitleStyles.next(s.color))
    fun cycleBackground(s: SubtitleStyle) = s.copy(background = SubtitleStyles.next(s.background))
    fun cycleEdge(s: SubtitleStyle) = s.copy(edge = SubtitleStyles.next(s.edge))
}
