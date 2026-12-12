package it.homecinema.tv.data.tmdb

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import it.homecinema.tv.library.tmdb.MetadataLanguageStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** The metadata language choice, in the same private "tmdb" DataStore as the key (not encrypted: not a secret). */
class MetadataLanguageStore(private val context: Context) : MetadataLanguageStorage {
    private val field = stringPreferencesKey("metadata_language")

    override suspend fun load(): String? = withContext(Dispatchers.IO) {
        context.tmdbDataStore.data.first()[field]
    }

    override suspend fun save(value: String) {
        withContext(Dispatchers.IO) { context.tmdbDataStore.edit { it[field] = value } }
    }
}
