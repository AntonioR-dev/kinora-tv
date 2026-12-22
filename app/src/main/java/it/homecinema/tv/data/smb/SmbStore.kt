package it.homecinema.tv.data.smb

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import it.homecinema.tv.source.LegacyFolder
import it.homecinema.tv.source.LegacySmb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private val Context.smbDataStore by preferencesDataStore(name = "smb")

/**
 * The single folder saved by versions before the source registry. Only read, to build the registry, and
 * deleted when that folder is removed. Nothing is written here any more.
 */
class SmbStore(private val context: Context) : LegacySmb {
    private val host = stringPreferencesKey("host")
    private val share = stringPreferencesKey("share")
    private val folder = stringPreferencesKey("folder")
    private val username = stringPreferencesKey("username")
    private val domain = stringPreferencesKey("domain")
    private val password = stringPreferencesKey("password")
    private val guest = booleanPreferencesKey("guest")

    /** Null if nothing is saved. Throws if it cannot be read. The password stays encrypted. */
    override suspend fun read(): LegacyFolder? = withContext(Dispatchers.IO) {
        val saved = context.smbDataStore.data.first()
        val asGuest = saved[guest] == true
        LegacyFolder(
            host = saved[host] ?: return@withContext null,
            share = saved[share] ?: return@withContext null,
            folder = saved[folder].orEmpty(),
            username = if (asGuest) "" else saved[username] ?: return@withContext null,
            domain = if (asGuest) "" else saved[domain].orEmpty(),
            encryptedPassword = if (asGuest) null else saved[password] ?: return@withContext null,
            guest = asGuest,
        )
    }

    /** Deletes the saved folder and the encrypted password. */
    override suspend fun clear() = withContext(Dispatchers.IO) {
        context.smbDataStore.edit { it.clear() }
        Unit
    }
}
