package it.homecinema.tv.source

import android.content.Context
import androidx.core.content.edit
import it.homecinema.tv.profile.ProfileKeys

/** The source each profile has chosen (only its id). */
object SourcePrefs {
    private const val FILE = "source_prefs"
    private const val BASE = "source"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun key(profileId: String) = ProfileKeys.key(BASE, profileId)

    fun get(context: Context, profileId: String): String? = prefs(context).getString(key(profileId), null)

    fun set(context: Context, profileId: String, sourceId: String) {
        prefs(context).edit { putString(key(profileId), sourceId) }
    }

    fun has(context: Context, profileId: String): Boolean = prefs(context).contains(key(profileId))

    fun remove(context: Context, profileId: String) {
        prefs(context).edit { remove(key(profileId)) }
    }

    /** The keys saved for any profile. */
    fun keys(context: Context): List<String> = prefs(context).all.keys.toList()

    fun choices(context: Context): SourceChoices {
        val app = context.applicationContext
        return object : SourceChoices {
            override fun get(profileId: String): String? = get(app, profileId)
            override fun set(profileId: String, sourceId: String) = SourcePrefs.set(app, profileId, sourceId)
        }
    }
}
