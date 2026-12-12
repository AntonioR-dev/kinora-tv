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
import it.homecinema.tv.ui.catalog.CatalogView
import it.homecinema.tv.ui.catalog.MediaType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

// Only one DataStore per file in the whole process: two instances on the same file fail.
private val Context.viewPrefsStore: DataStore<Preferences> by preferencesDataStore(name = "view_prefs")

private val MOVIE_VIEW = stringPreferencesKey("movie_view")
private val SHOW_VIEW = stringPreferencesKey("show_view")

// Old keys (`true` = list): only read as a fallback, never rewritten or deleted.
private val MOVIE_LIST = booleanPreferencesKey("movie_list")
private val SHOW_LIST = booleanPreferencesKey("show_list")

/** View chosen per section ([CatalogView], the grid by default), saved under the enum name. */
class ViewPrefs(context: Context) {
    private val store = context.applicationContext.viewPrefsStore

    private val data: Flow<Preferences> = store.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    // Fixed flows: whoever collects them in composition always receives the same instance.
    private val movieView: Flow<CatalogView> = viewFlow(MOVIE_VIEW, MOVIE_LIST)
    private val showView: Flow<CatalogView> = viewFlow(SHOW_VIEW, SHOW_LIST)

    fun view(section: MediaType): Flow<CatalogView> = when (section) {
        MediaType.MOVIE -> movieView
        MediaType.SHOW -> showView
    }

    suspend fun set(section: MediaType, view: CatalogView) {
        store.edit { it[viewKeyOf(section)] = view.name }
    }

    private fun viewFlow(key: Preferences.Key<String>, legacy: Preferences.Key<Boolean>): Flow<CatalogView> =
        data.map { CatalogView.resolve(it[key], it[legacy]) }.distinctUntilChanged()

    private fun viewKeyOf(section: MediaType) = when (section) {
        MediaType.MOVIE -> MOVIE_VIEW
        MediaType.SHOW -> SHOW_VIEW
    }
}

/** [ViewPrefs] bound to the app context (lightweight: the DataStore is shared). */
@Composable
fun rememberViewPrefs(): ViewPrefs {
    val context = LocalContext.current
    return remember(context) { ViewPrefs(context) }
}
