package it.homecinema.tv.library.tmdb

import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Persistence of the metadata language choice. */
interface MetadataLanguageStorage {
    suspend fun load(): String?
    suspend fun save(value: String)
}

/**
 * The "Metadata language" setting: either [MetadataLanguage.SYSTEM] (same as the interface, the default)
 * or a supported tag. No Android classes here.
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
) {
    private val mutex = Mutex()
    private var loaded = false
    private val _choice = MutableStateFlow(MetadataLanguage.SYSTEM)

    /** The saved choice. Before [load] completes it is [MetadataLanguage.SYSTEM]. */
    val choice: StateFlow<String> = _choice.asStateFlow()

    /**
     * Reads the saved choice. Idempotent once a read succeeds; a failed read leaves the default and is retried
     * by the next call. When no choice was ever saved: an existing library from before the setting (metadata
     * without a language) keeps [MetadataLanguage.LEGACY], otherwise [MetadataLanguage.SYSTEM] is saved, so the
     * decision is taken only once.
     */
    suspend fun load() {
        mutex.withLock {
            if (loaded) return
            val saved = try {
                storage.load()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                return // not read: nothing is decided, the next call tries again
            }
            if (MetadataLanguage.isSupported(saved)) {
                _choice.value = saved!!
            } else if (saved == null) {
                val legacy = try {
                    hasLegacyLibrary()
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                val initial = if (legacy) MetadataLanguage.LEGACY else MetadataLanguage.SYSTEM
                _choice.value = initial
                try {
                    storage.save(initial)
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Not saved: the choice holds for now, the decision is taken again by the next load().
                    return
                }
            }
            loaded = true
        }
    }

    /** Saves a new choice (a supported tag or [MetadataLanguage.SYSTEM]). False if unchanged or not saved. */
    suspend fun set(value: String): Boolean {
        load()
        val v = if (MetadataLanguage.isSupported(value)) value else MetadataLanguage.SYSTEM
        return mutex.withLock {
            if (v == _choice.value) return@withLock false
            try {
                storage.save(v)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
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
