package it.homecinema.tv.data.smb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.smbDataStore by preferencesDataStore(name = "smb")

/** Default folder and login. The password is encrypted with an Android Keystore key. */
class SmbStore(private val context: Context) {
    private val host = stringPreferencesKey("host")
    private val share = stringPreferencesKey("share")
    private val folder = stringPreferencesKey("folder")
    private val username = stringPreferencesKey("username")
    private val domain = stringPreferencesKey("domain")
    private val password = stringPreferencesKey("password")
    private val guest = booleanPreferencesKey("guest")

    /** Null if nothing is saved or the password can no longer be decrypted. */
    suspend fun load(): SmbServer? = withContext(Dispatchers.IO) {
        val saved = context.smbDataStore.data.first()
        if (saved[guest] == true) {
            return@withContext SmbServer(
                host = saved[host] ?: return@withContext null,
                share = saved[share] ?: return@withContext null,
                folder = saved[folder].orEmpty(),
                username = "",
                domain = "",
                password = "",
                guest = true,
            )
        }
        val secret = saved[password]?.let { runCatching { decrypt(it) }.getOrNull() }
            ?: return@withContext null
        SmbServer(
            host = saved[host] ?: return@withContext null,
            share = saved[share] ?: return@withContext null,
            folder = saved[folder].orEmpty(),
            username = saved[username] ?: return@withContext null,
            domain = saved[domain].orEmpty(),
            password = secret,
        )
    }

    suspend fun save(server: SmbServer) = withContext(Dispatchers.IO) {
        // A guest login keeps no user and no encrypted password at all.
        val secret = if (server.guest) null else encrypt(server.password)
        context.smbDataStore.edit {
            it[host] = server.host
            it[share] = server.share
            it[folder] = server.folder
            it[guest] = server.guest
            if (secret == null) {
                it.remove(username)
                it.remove(domain)
                it.remove(password)
            } else {
                it[username] = server.username
                it[domain] = server.domain
                it[password] = secret
            }
        }
        Unit
    }

    /** Deletes the saved folder and the encrypted password. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        context.smbDataStore.edit { it.clear() }
        Unit
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return encode(cipher.iv) + ":" + encode(data)
    }

    private fun decrypt(stored: String): String {
        val (iv, data) = stored.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return cipher.doFinal(data).toString(Charsets.UTF_8)
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "film.smb.password"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
