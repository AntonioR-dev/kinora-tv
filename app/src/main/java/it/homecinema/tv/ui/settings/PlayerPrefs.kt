package it.homecinema.tv.ui.settings

import android.content.Context

/** Player settings. Plain SharedPreferences, like [LanguagePrefs]. */
object PlayerPrefs {
    private const val FILE = "player_prefs"
    private const val KEY_ONLINE_SEGMENTS = "online_segments"

    /** Whether skip intro/recap data may be fetched from TheIntroDB. On by default. */
    fun onlineSegments(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_ONLINE_SEGMENTS, true)

    fun setOnlineSegments(context: Context, on: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_ONLINE_SEGMENTS, on).apply()
    }
}
