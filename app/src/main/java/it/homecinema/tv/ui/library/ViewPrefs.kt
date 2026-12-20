package it.homecinema.tv.ui.library

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import it.homecinema.tv.profile.ActiveProfilePrefs
import it.homecinema.tv.profile.GuestMode
import it.homecinema.tv.profile.ProfileKeys
import it.homecinema.tv.ui.catalog.CatalogView
import it.homecinema.tv.ui.catalog.MediaType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import java.io.IOException

// Only one DataStore per file in the whole process: two instances on the same file fail.
private val Context.viewPrefsStore: DataStore<Preferences> by preferencesDataStore(name = "view_prefs")

private const val MOVIE_VIEW = "movie_view"
private const val SHOW_VIEW = "show_view"

// Old keys (`true` = list), of the "default" profile only: read as a fallback, never rewritten or deleted.
private val MOVIE_LIST = booleanPreferencesKey("movie_list")
private val SHOW_LIST = booleanPreferencesKey("show_list")

/** View chosen per section and profile ([CatalogView], the grid by default), saved under the enum name. */
class ViewPrefs(context: Context, private val profileId: String = ActiveProfilePrefs.ownerOrDefault(context)) {
    private val store = context.applicationContext.viewPrefsStore

    private val data: Flow<Preferences> = store.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    // Fixed flows: whoever collects them in composition always receives the same instance.
    private val movieView: Flow<CatalogView> = viewFlow(MediaType.MOVIE, MOVIE_LIST)
    private val showView: Flow<CatalogView> = viewFlow(MediaType.SHOW, SHOW_LIST)

    fun view(section: MediaType): Flow<CatalogView> = when (section) {
        MediaType.MOVIE -> movieView
        MediaType.SHOW -> showView
    }

    /** The guest's choice is kept in memory only. */
    suspend fun set(section: MediaType, view: CatalogView) {
        if (GuestMode.active) {
            guestViews.value += section to view
            return
        }
        store.edit { it[viewKeyOf(section)] = view.name }
    }

    private fun viewFlow(section: MediaType, legacy: Preferences.Key<Boolean>): Flow<CatalogView> {
        val key = viewKeyOf(section)
        val fallback = legacy.takeIf { profileId == ProfileKeys.DEFAULT_ID }
        return combine(data, guestViews) { prefs, guest ->
            guest[section]?.takeIf { GuestMode.active } ?: CatalogView.resolve(prefs[key], fallback?.let { prefs[it] })
        }.distinctUntilChanged()
    }

    private fun viewKeyOf(section: MediaType) = stringPreferencesKey(
        ProfileKeys.key(
            when (section) {
                MediaType.MOVIE -> MOVIE_VIEW
                MediaType.SHOW -> SHOW_VIEW
            },
            profileId,
        ),
    )

    companion object {
        private val guestViews = MutableStateFlow<Map<MediaType, CatalogView>>(emptyMap())

        suspend fun has(context: Context, profileId: String): Boolean {
            val prefs = try {
                context.applicationContext.viewPrefsStore.data.first()
            } catch (_: IOException) {
                return false // unreadable: nothing is saved there for anyone
            }
            return keysOf(profileId).any { it in prefs }
        }

        suspend fun keys(context: Context): List<String> = try {
            context.applicationContext.viewPrefsStore.data.first().asMap().keys.map { it.name }
        } catch (_: IOException) {
            emptyList()
        }

        /** For a deleted profile. */
        suspend fun remove(context: Context, profileId: String) {
            context.applicationContext.viewPrefsStore.edit { prefs -> keysOf(profileId).forEach { prefs.remove(it) } }
        }

        private fun keysOf(profileId: String): List<Preferences.Key<*>> {
            val current = listOf(MOVIE_VIEW, SHOW_VIEW).map { stringPreferencesKey(ProfileKeys.key(it, profileId)) }
            return if (profileId == ProfileKeys.DEFAULT_ID) current + MOVIE_LIST + SHOW_LIST else current
        }

        /** Every guest starts again from the saved views. */
        fun resetGuestViews() {
            guestViews.value = emptyMap()
        }
    }
}

/** [ViewPrefs] bound to the app context (lightweight: the DataStore is shared). */
@Composable
fun rememberViewPrefs(): ViewPrefs {
    val context = LocalContext.current
    return remember(context) { ViewPrefs(context) }
}
