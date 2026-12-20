package it.homecinema.tv.profile

import android.content.Context

/** Which profile's personal preferences are in use. */
interface OwnerStorage {
    /** null until a profile has been selected. */
    fun owner(): String?
    fun setOwner(id: String)
    /** No profile is left. */
    fun clear()
}

/**
 * The id of the last real profile (never the guest), whose personal preferences are "live". Plain
 * SharedPreferences: it is read synchronously by `MainActivity.attachBaseContext`, through the language.
 */
object ActiveProfilePrefs {
    private const val FILE = "profile_prefs"
    private const val KEY_OWNER = "prefs_owner"

    fun owner(context: Context): String? =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_OWNER, null)

    fun ownerOrDefault(context: Context): String = owner(context) ?: ProfileKeys.DEFAULT_ID

    fun setOwner(context: Context, id: String) {
        // commit(): the activity may be recreated right after and must read the new value.
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_OWNER, id).commit()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY_OWNER).commit()
    }

    fun storage(context: Context): OwnerStorage {
        val app = context.applicationContext
        return object : OwnerStorage {
            override fun owner(): String? = owner(app)
            override fun setOwner(id: String) = ActiveProfilePrefs.setOwner(app, id)
            override fun clear() = ActiveProfilePrefs.clear(app)
        }
    }
}
