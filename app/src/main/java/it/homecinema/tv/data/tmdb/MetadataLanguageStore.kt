package it.homecinema.tv.data.tmdb

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import it.homecinema.tv.library.tmdb.MetadataLanguageStorage
import it.homecinema.tv.profile.ProfileKeys
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * The metadata language choice of each profile, in the same private "tmdb" DataStore as the key (not
 * encrypted: not a secret). Only the profile's own entry is ever touched.
 */
class MetadataLanguageStore(private val context: Context) : MetadataLanguageStorage {
    private fun field(profileId: String) = stringPreferencesKey(ProfileKeys.key("metadata_language", profileId))

    override suspend fun load(profileId: String): String? = withContext(Dispatchers.IO) {
        context.tmdbDataStore.data.first()[field(profileId)]
    }

    override suspend fun save(profileId: String, value: String) {
        withContext(Dispatchers.IO) { context.tmdbDataStore.edit { it[field(profileId)] = value } }
    }

    /** Every key of the store, whatever it holds: only names are read. */
    suspend fun keys(): List<String> = withContext(Dispatchers.IO) {
        try {
            context.tmdbDataStore.data.first().asMap().keys.map { it.name }
        } catch (_: IOException) {
            emptyList() // unreadable: the other leftovers can still be found
        }
    }

    suspend fun remove(profileId: String) {
        withContext(Dispatchers.IO) { context.tmdbDataStore.edit { it.remove(field(profileId)) } }
    }
}
