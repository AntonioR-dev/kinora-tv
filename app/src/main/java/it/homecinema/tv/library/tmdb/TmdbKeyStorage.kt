package it.homecinema.tv.library.tmdb

/** Persistence of the key typed by the user. The Android implementation encrypts it at rest. */
interface TmdbKeyStorage {
    /** The saved key, or null when none is saved or it can no longer be decrypted. */
    suspend fun load(): String?

    suspend fun save(key: String)

    suspend fun clear()
}
