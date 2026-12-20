package it.homecinema.tv.ui.settings

import android.content.Context
import it.homecinema.tv.profile.ActiveProfilePrefs
import it.homecinema.tv.profile.GuestMode
import it.homecinema.tv.profile.ProfileKeys
import it.homecinema.tv.ui.player.SubtitleStyle
import it.homecinema.tv.ui.player.SubtitleStyles

/** Subtitle look of the profile in use. Plain SharedPreferences (enum names as strings), like [PlayerPrefs]. */
object SubtitlePrefs {
    private const val FILE = "subtitle_prefs"
    private const val KEY_SIZE = "size"
    private const val KEY_COLOR = "color"
    private const val KEY_BACKGROUND = "background"
    private const val KEY_EDGE = "edge"

    fun load(context: Context): SubtitleStyle {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val id = ActiveProfilePrefs.ownerOrDefault(context)
        return SubtitleStyles.fromStored(
            p.getString(ProfileKeys.key(KEY_SIZE, id), null),
            p.getString(ProfileKeys.key(KEY_COLOR, id), null),
            p.getString(ProfileKeys.key(KEY_BACKGROUND, id), null),
            p.getString(ProfileKeys.key(KEY_EDGE, id), null),
        )
    }

    private val KEYS = listOf(KEY_SIZE, KEY_COLOR, KEY_BACKGROUND, KEY_EDGE)

    fun has(context: Context, profileId: String): Boolean {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return KEYS.any { p.contains(ProfileKeys.key(it, profileId)) }
    }

    fun keys(context: Context): List<String> =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).all.keys.toList()

    /** For a deleted profile. */
    fun remove(context: Context, profileId: String) {
        val edit = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
        KEYS.forEach { edit.remove(ProfileKeys.key(it, profileId)) }
        edit.commit()
    }

    /** Nothing is written for the guest. */
    fun save(context: Context, style: SubtitleStyle) {
        if (GuestMode.active) return
        val id = ActiveProfilePrefs.ownerOrDefault(context)
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(ProfileKeys.key(KEY_SIZE, id), style.size.name)
            .putString(ProfileKeys.key(KEY_COLOR, id), style.color.name)
            .putString(ProfileKeys.key(KEY_BACKGROUND, id), style.background.name)
            .putString(ProfileKeys.key(KEY_EDGE, id), style.edge.name)
            .apply()
    }
}
