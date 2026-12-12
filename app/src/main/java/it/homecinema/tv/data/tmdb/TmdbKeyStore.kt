package it.homecinema.tv.data.tmdb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import it.homecinema.tv.library.tmdb.TmdbKeyStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal val Context.tmdbDataStore by preferencesDataStore(name = "tmdb")

/**
 * The TMDb key typed by the user, encrypted with an Android Keystore key (AES/GCM, own alias) and stored
 * in a private DataStore. The code deliberately mirrors the SMB password store without sharing it, so a
 * change here can never make the saved SMB password unreadable. Nothing here logs.
 */
class TmdbKeyStore(private val context: Context) : TmdbKeyStorage {
    private val userKey = stringPreferencesKey("user_key")

    /** Null if nothing is saved or the value can no longer be decrypted (the stale entry is deleted). */
    override suspend fun load(): String? = withContext(Dispatchers.IO) {
        val stored = context.tmdbDataStore.data.first()[userKey] ?: return@withContext null
        val plain = runCatching { decrypt(stored) }.getOrNull()
        if (plain == null) context.tmdbDataStore.edit { it.remove(userKey) }
        plain
    }

    override suspend fun save(key: String) {
        withContext(Dispatchers.IO) {
            val secret = encrypt(key)
            context.tmdbDataStore.edit { it[userKey] = secret }
        }
    }

    override suspend fun clear() {
        withContext(Dispatchers.IO) {
            context.tmdbDataStore.edit { it.remove(userKey) }
        }
    }

    private fun secretKey(): SecretKey {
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
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return encode(cipher.iv) + ":" + encode(data)
    }

    private fun decrypt(stored: String): String {
        val (iv, data) = stored.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(data).toString(Charsets.UTF_8)
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "film.tmdb.key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
