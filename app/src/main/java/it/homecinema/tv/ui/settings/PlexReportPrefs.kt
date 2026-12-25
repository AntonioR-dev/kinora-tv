package it.homecinema.tv.ui.settings

import android.content.Context
import androidx.core.content.edit
import it.homecinema.tv.profile.ProfileKeys

/**
 * Whether a profile tells a Plex server what it watches, saved per profile and source. Nothing saved means no.
 * The guest has no value: see [plexReporting].
 */
object PlexReportPrefs {
    private const val FILE = "plex_report_prefs"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun get(context: Context, sourceId: String, profileId: String): Boolean? =
        prefs(context).all[plexReportKey(sourceId, profileId)] as? Boolean

    fun set(context: Context, sourceId: String, profileId: String, on: Boolean) {
        prefs(context).edit { putBoolean(plexReportKey(sourceId, profileId), on) }
    }

    fun has(context: Context, profileId: String): Boolean = keys(context).any { isPlexReportOfProfile(it, profileId) }

    /** The keys saved for any profile. */
    fun keys(context: Context): List<String> = prefs(context).all.keys.toList()

    /** For a deleted profile. */
    fun removeProfile(context: Context, profileId: String) = remove(context) { isPlexReportOfProfile(it, profileId) }

    /** For a removed source. */
    fun removeSource(context: Context, sourceId: String) = remove(context) { isPlexReportOfSource(it, sourceId) }

    private fun remove(context: Context, which: (String) -> Boolean) {
        val found = keys(context).filter(which)
        if (found.isNotEmpty()) prefs(context).edit(commit = true) { found.forEach { remove(it) } }
    }
}

private const val REPORT_BASE = "report:"

/** Neither a source id nor a profile id holds "@". */
fun plexReportKey(sourceId: String, profileId: String): String = ProfileKeys.key(REPORT_BASE + sourceId, profileId)

fun isPlexReportOfSource(key: String, sourceId: String): Boolean = key.substringBefore('@') == REPORT_BASE + sourceId

fun isPlexReportOfProfile(key: String, profileId: String): Boolean =
    key.startsWith(REPORT_BASE) && key == ProfileKeys.key(key.substringBefore('@'), profileId)

/** The guest never reports, whatever is saved. */
fun plexReporting(guest: Boolean, stored: Boolean?): Boolean = !guest && stored == true
