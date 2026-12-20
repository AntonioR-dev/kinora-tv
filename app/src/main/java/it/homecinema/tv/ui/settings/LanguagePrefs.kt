package it.homecinema.tv.ui.settings

import android.content.Context
import android.content.res.Configuration
import it.homecinema.tv.BuildConfig
import it.homecinema.tv.profile.ActiveProfilePrefs
import it.homecinema.tv.profile.GuestMode
import it.homecinema.tv.profile.ProfileKeys
import java.util.Locale

/**
 * The saved UI language. Plain SharedPreferences (not DataStore): [wrap] runs in
 * `Activity.attachBaseContext`, which is synchronous and happens before anything else.
 */
object LanguagePrefs {
    private const val FILE = "language_prefs"
    private const val KEY = "language"

    /** Set just before recreating the activity from Settings, so Settings is reopened afterwards. */
    @Volatile private var reopenSettings = false

    /** The saved language of [profileId], by default the profile in use. */
    fun get(context: Context, profileId: String = ActiveProfilePrefs.ownerOrDefault(context)): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString(ProfileKeys.key(KEY, profileId), null) ?: AppLanguages.SYSTEM

    /** Nothing is written for the guest. */
    fun save(context: Context, value: String) {
        if (GuestMode.active) return
        val key = ProfileKeys.key(KEY, ActiveProfilePrefs.ownerOrDefault(context))
        // commit(): the activity is recreated right after and must read the new value.
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(key, value).commit()
    }

    fun has(context: Context, profileId: String): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).contains(ProfileKeys.key(KEY, profileId))

    fun keys(context: Context): List<String> =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).all.keys.toList()

    /** For a deleted profile. */
    fun remove(context: Context, profileId: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(ProfileKeys.key(KEY, profileId)).commit()
    }

    /** The locale of the language the interface really shows (see [AppLanguages.effectiveLocale]); never the raw device locale. */
    fun effectiveLocale(context: Context, profileId: String = ActiveProfilePrefs.ownerOrDefault(context)): Locale = AppLanguages.effectiveLocale(
        saved = get(context, profileId),
        systemLocale = android.content.res.Resources.getSystem().configuration.locales.get(0),
        languages = AppLanguages.available(BuildConfig.DEBUG),
    )

    fun requestReopenSettings() {
        reopenSettings = true
    }

    /** True once if the last recreation came from the language screen. */
    fun consumeReopenSettings(): Boolean = reopenSettings.also { reopenSettings = false }

    /**
     * [base] with the saved language applied, also as the JVM default so Locale.getDefault() (number
     * formats, language names) matches the UI. With "System" the default goes back to the device locale
     * (the process may still hold the previous choice).
     */
    fun wrap(base: Context): Context {
        val locale = applyDefaultLocale(base, base.resources.configuration.locales.get(0)) ?: return base
        // Minimal override: only the locale, so orientation, screen size, keyboard and the rest keep
        // following the system instead of being frozen at the values of this moment.
        return base.createConfigurationContext(Configuration().apply { setLocale(locale) })
    }

    /**
     * Sets the JVM default locale for the saved language and returns it, or returns null after putting the
     * default back to [systemLocale] when the saved value is "System". Safe to call repeatedly.
     */
    fun applyDefaultLocale(context: Context, systemLocale: Locale?): Locale? {
        val locale = AppLanguages.resolve(get(context), AppLanguages.available(BuildConfig.DEBUG))
        if (locale == null) {
            if (systemLocale != null && systemLocale != Locale.getDefault()) Locale.setDefault(systemLocale)
            return null
        }
        Locale.setDefault(locale)
        return locale
    }
}
