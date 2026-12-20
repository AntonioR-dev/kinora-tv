package it.homecinema.tv.library.tmdb

import it.homecinema.tv.profile.ProfileKeys
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Persistence of the metadata language choice of each profile. */
interface MetadataLanguageStorage {
    suspend fun load(profileId: String): String?
    suspend fun save(profileId: String, value: String)
}

/**
 * The "Metadata language" setting of the profile in use: either [MetadataLanguage.SYSTEM] (same as the
 * interface, the default) or a supported tag. No Android classes here.
 */
class MetadataLanguageSetting(
    private val storage: MetadataLanguageStorage,
    /** The language the interface really shows (not the device language). */
    private val uiLocale: () -> Locale = { Locale.getDefault() },
    /**
     * True when a library saved by an older version exists (metadata without a language, always [MetadataLanguage.LEGACY]).
     * Used once, when no choice was ever saved, to keep that language instead of silently re-downloading everything.
     */
    private val hasLegacyLibrary: suspend () -> Boolean = { false },
    /** Whose choice applies until [reloadFor] is called. */
    private val initialProfile: () -> String = { ProfileKeys.DEFAULT_ID },
    /** False once the "default" profile has been deleted: its legacy decision is not taken (nor saved) again. */
    private val legacyDataAlive: suspend () -> Boolean = { true },
) {
    private val mutex = Mutex()
    private var loaded = false // under mutex
    private var profile: String? = null // under mutex

    /** The guest is in use: the choice shown is the last profile's and nothing is written. */
    @Volatile var readOnly = false
    private val _choice = MutableStateFlow(MetadataLanguage.SYSTEM)

    /** The saved choice. Before [load] completes it is [MetadataLanguage.SYSTEM]. */
    val choice: StateFlow<String> = _choice.asStateFlow()

    /**
     * Reads the saved choice. Idempotent once a read succeeds; a failed read leaves the default and is retried
     * by the next call. When the "default" profile (the data saved before profiles) never saved a choice: an
     * existing library from before the setting (metadata without a language) keeps [MetadataLanguage.LEGACY],
     * otherwise [MetadataLanguage.SYSTEM] is saved, so the decision is taken only once. Other profiles start
     * from [MetadataLanguage.SYSTEM] and nothing is written for them.
     */
    suspend fun load() {
        mutex.withLock { if (!loaded) read() }
    }

    /** Switches to the choice of [profileId] and reads it. */
    suspend fun reloadFor(profileId: String) {
        mutex.withLock {
            profile = profileId
            loaded = false
            read()
        }
    }

    /** No profile is left (the last one was deleted): the default, without reading or writing anything. */
    suspend fun reset() {
        mutex.withLock {
            profile = null
            _choice.value = MetadataLanguage.SYSTEM
            loaded = true
        }
    }

    private fun current(): String = profile ?: initialProfile()

    /** Under [mutex]. */
    private suspend fun read() {
        val id = current()
        val saved = try {
            storage.load(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _choice.value = MetadataLanguage.SYSTEM // never another profile's choice
            return // not read: nothing is decided, the next call tries again
        }
        if (MetadataLanguage.isSupported(saved)) {
            _choice.value = saved!!
        } else if (saved == null && id == ProfileKeys.DEFAULT_ID && legacyDataAlive()) {
            val legacy = try {
                hasLegacyLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            val initial = if (legacy) MetadataLanguage.LEGACY else MetadataLanguage.SYSTEM
            _choice.value = initial
            if (!readOnly) {
                try {
                    storage.save(id, initial)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Not saved: the choice holds for now, the decision is taken again by the next load().
                    return
                }
            }
        } else {
            _choice.value = MetadataLanguage.SYSTEM
        }
        loaded = true
    }

    /**
     * Saves a new choice (a supported tag or [MetadataLanguage.SYSTEM]). False if unchanged, not saved, or
     * [readOnly].
     */
    suspend fun set(value: String): Boolean {
        load()
        val v = if (MetadataLanguage.isSupported(value)) value else MetadataLanguage.SYSTEM
        return mutex.withLock {
            if (readOnly || v == _choice.value) return@withLock false
            try {
                storage.save(current(), v)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withLock false
            }
            _choice.value = v
            true
        }
    }

    /** The tag in force for the current [choice] and UI language (no waiting for [load]). */
    fun effectiveNow(): String = MetadataLanguage.effective(_choice.value, uiLocale())

    /** The tag "same as the interface" resolves to, whatever the saved choice is. */
    fun systemNow(): String = MetadataLanguage.fromUiLocale(uiLocale())

    /** Like [effectiveNow], after making sure the saved choice has been read. */
    suspend fun effective(): String {
        load()
        return effectiveNow()
    }

    /** Language of the one retry of a search that was not confident (see [MetadataLanguage.searchFallback]). */
    fun searchFallback(chosen: String): String? = MetadataLanguage.searchFallback(chosen, uiLocale())
}
