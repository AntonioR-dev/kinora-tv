package it.homecinema.tv.ui.settings

import android.content.Context
import androidx.core.content.edit
import it.homecinema.tv.update.UpdateStore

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

    /** The state of the update check, in the same file. */
    fun updateStore(context: Context): UpdateStore = object : UpdateStore {
        private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

        override var automatic: Boolean
            get() = prefs.getBoolean("update_auto", true)
            set(value) = prefs.edit { putBoolean("update_auto", value) }

        override var lastAttemptMs: Long
            get() = prefs.getLong("update_last_attempt_ms", 0L)
            set(value) = prefs.edit { putLong("update_last_attempt_ms", value) }

        override var retryAfterMs: Long
            get() = prefs.getLong("update_retry_after_ms", 0L)
            set(value) = prefs.edit { putLong("update_retry_after_ms", value) }

        override var latestTag: String?
            get() = prefs.getString("update_latest_tag", null)
            set(value) = prefs.edit { putString("update_latest_tag", value) }
    }
}
