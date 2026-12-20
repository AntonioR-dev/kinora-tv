package it.homecinema.tv.ui.settings

import android.content.Context
import it.homecinema.tv.profile.ActiveProfilePrefs
import it.homecinema.tv.profile.GuestMode
import it.homecinema.tv.profile.ProfileKeys

/** Playback preferences of the profile in use. Plain SharedPreferences, like [SubtitlePrefs]. */
object PlaybackPrefs {
    private const val FILE = "playback_prefs"
    private const val KEY_AUTOPLAY = "next_auto"
    private const val KEY_LEAD = "next_lead_s"
    private const val KEY_SEEK_STEP = "seek_step"
    private const val KEY_AUDIO_LANG = "audio_lang"
    private const val KEY_SUB_MODE = "sub_mode"
    private const val KEY_SUB_LANG = "sub_lang"

    private val KEYS = listOf(KEY_AUTOPLAY, KEY_LEAD, KEY_SEEK_STEP, KEY_AUDIO_LANG, KEY_SUB_MODE, KEY_SUB_LANG)

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(context: Context): PlaybackSettings {
        val all = prefs(context).all
        val id = ActiveProfilePrefs.ownerOrDefault(context)
        return PlaybackSettings.fromStored(
            all[ProfileKeys.key(KEY_AUTOPLAY, id)] as? Boolean,
            all[ProfileKeys.key(KEY_LEAD, id)] as? Int,
            all[ProfileKeys.key(KEY_SEEK_STEP, id)] as? String,
        )
    }

    /** Nothing is written for the guest. */
    fun save(context: Context, settings: PlaybackSettings) {
        if (GuestMode.active) return
        val id = ActiveProfilePrefs.ownerOrDefault(context)
        prefs(context).edit()
            .putBoolean(ProfileKeys.key(KEY_AUTOPLAY, id), settings.autoplay)
            .putInt(ProfileKeys.key(KEY_LEAD, id), settings.leadSeconds)
            .putString(ProfileKeys.key(KEY_SEEK_STEP, id), settings.seekStep.stored)
            .apply()
    }

    fun loadTracks(context: Context): TrackSettings {
        val all = prefs(context).all
        val id = ActiveProfilePrefs.ownerOrDefault(context)
        return TrackSettings.fromStored(
            all[ProfileKeys.key(KEY_AUDIO_LANG, id)] as? String,
            all[ProfileKeys.key(KEY_SUB_MODE, id)] as? String,
            all[ProfileKeys.key(KEY_SUB_LANG, id)] as? String,
        )
    }

    /** Nothing is written for the guest. */
    fun saveTracks(context: Context, settings: TrackSettings) {
        if (GuestMode.active) return
        val id = ActiveProfilePrefs.ownerOrDefault(context)
        prefs(context).edit()
            .putString(ProfileKeys.key(KEY_AUDIO_LANG, id), settings.audioLang)
            .putString(ProfileKeys.key(KEY_SUB_MODE, id), settings.subMode.stored)
            .putString(ProfileKeys.key(KEY_SUB_LANG, id), settings.subLang)
            .apply()
    }

    fun has(context: Context, profileId: String): Boolean =
        KEYS.any { prefs(context).contains(ProfileKeys.key(it, profileId)) }

    fun keys(context: Context): List<String> = prefs(context).all.keys.toList()

    /** For a deleted profile. */
    fun remove(context: Context, profileId: String) {
        val edit = prefs(context).edit()
        KEYS.forEach { edit.remove(ProfileKeys.key(it, profileId)) }
        edit.commit()
    }
}
