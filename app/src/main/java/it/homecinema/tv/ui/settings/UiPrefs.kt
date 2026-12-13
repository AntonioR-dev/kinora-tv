package it.homecinema.tv.ui.settings

import android.content.Context

/** Interface settings. Plain SharedPreferences, like [PlayerPrefs]. */
object UiPrefs {
    private const val FILE = "ui_prefs"
    private const val KEY_LAUNCH_ANIMATION = "launch_animation"

    /** Whether the logo animation plays when the app starts. On by default. */
    fun launchAnimation(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_LAUNCH_ANIMATION, true)

    fun setLaunchAnimation(context: Context, on: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_LAUNCH_ANIMATION, on).apply()
    }
}
