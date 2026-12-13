package it.homecinema.tv.ui.settings

import android.content.Context
import it.homecinema.tv.ui.player.SubtitleStyle
import it.homecinema.tv.ui.player.SubtitleStyles

/** Subtitle look. Plain SharedPreferences (enum names as strings), like [PlayerPrefs]. */
object SubtitlePrefs {
    private const val FILE = "subtitle_prefs"
    private const val KEY_SIZE = "size"
    private const val KEY_COLOR = "color"
    private const val KEY_BACKGROUND = "background"
    private const val KEY_EDGE = "edge"

    fun load(context: Context): SubtitleStyle {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return SubtitleStyles.fromStored(
            p.getString(KEY_SIZE, null),
            p.getString(KEY_COLOR, null),
            p.getString(KEY_BACKGROUND, null),
            p.getString(KEY_EDGE, null),
        )
    }

    fun save(context: Context, style: SubtitleStyle) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_SIZE, style.size.name)
            .putString(KEY_COLOR, style.color.name)
            .putString(KEY_BACKGROUND, style.background.name)
            .putString(KEY_EDGE, style.edge.name)
            .apply()
    }
}
