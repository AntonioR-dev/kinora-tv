@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import android.graphics.Color
import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView

/**
 * Applies Kinora's own subtitle look (replaces the system caption style). Styling embedded in the file
 * (ASS colours, SRT italics) is kept, but its font sizes are ignored so the user's size wins.
 */
fun SubtitleView.applyKinoraStyle(style: SubtitleStyle, typeface: Typeface?) {
    setStyle(
        CaptionStyleCompat(
            style.color.argb,
            style.background.argb,
            Color.TRANSPARENT,
            SubtitleStyles.edgeTypeOf(style.edge),
            Color.BLACK,
            typeface,
        ),
    )
    setFractionalTextSize(style.size.fraction)
    setApplyEmbeddedStyles(true)
    setApplyEmbeddedFontSizes(false)
}
