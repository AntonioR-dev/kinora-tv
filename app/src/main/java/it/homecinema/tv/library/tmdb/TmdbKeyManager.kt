package it.homecinema.tv.library.tmdb

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

sealed interface SubmitResult {
    /** The text is not a TMDb key; nothing was sent or saved. */
    data object BadFormat : SubmitResult

    /** TMDb answered 401; the key was not saved. */
    data object Rejected : SubmitResult

    /** The key could not be written to storage. */
    data object SaveFailed : SubmitResult

    /** Saved. [check] is VALID, or UNREACHABLE when TMDb could not be asked (saved but not verified). */
    data class Saved(val check: KeyCheck) : SubmitResult
}

/**
 * Holds the key in use: the user's key (from [storage]) wins over [buildKey]. No Android classes here.
 * Nothing in this class logs, and no message it produces contains the key.
 *
 * @param verifier asks TMDb whether a credential works; it must never throw anything but cancellation.
 */
class TmdbKeyManager(
    private val storage: TmdbKeyStorage,
    private val buildKey: String,
    private val verifier: suspend (TmdbCredential) -> KeyCheck,
) {
    private val mutex = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    private var userKey: String? = null

    private val _state = MutableStateFlow(TmdbKeyRules.effective(null, buildKey))

    /** The key in use. Before [load] completes it only reflects the build key. */
    val state: StateFlow<EffectiveKey> = _state.asStateFlow()

    /** Suspends until [load] has read the stored key, then returns the key in use. */
    suspend fun awaitLoaded(): EffectiveKey {
        loaded.await()
        return _state.value
    }

    /**
     * Reads the stored key. Idempotent. If storage fails (for example the Keystore key was lost) the
     * user key is treated as absent.
     */
    suspend fun load() {
        mutex.withLock {
            if (loaded.isCompleted) return
            // A failed read (lost Keystore key, transient I/O) means "no user key" for this session. Storage
            // itself drops an entry it cannot decrypt; a transient error must not erase a good key.
            userKey = try {
                storage.load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            publish()
            loaded.complete(Unit)
        }
    }

    /** Checks the key in use. Null when there is none. */
    suspend fun verifyCurrent(): KeyCheck? {
        load()
        val credential = _state.value.credential ?: return null
        return verifier(credential)
    }

    /**
     * Validates the format, asks TMDb and saves the key unless TMDb rejects it. An unreachable TMDb still
     * saves it (the user can verify later).
     */
    suspend fun submit(raw: String): SubmitResult {
        load()
        val key = raw.trim()
        if (TmdbKeyRules.validateFormat(key) == KeyFormat.INVALID) return SubmitResult.BadFormat
        val credential = TmdbCredential.from(key) ?: return SubmitResult.BadFormat
        val check = verifier(credential)
        if (check == KeyCheck.INVALID) return SubmitResult.Rejected
        // Once the key is verified, saving and publishing it must not be torn apart by a cancellation
        // (the disk and the state would disagree until the next start).
        return withContext(NonCancellable) {
            mutex.withLock {
                try {
                    storage.save(key)
                } catch (e: Exception) {
                    return@withLock SubmitResult.SaveFailed
                }
                userKey = key
                publish()
                SubmitResult.Saved(check)
            }
        }
    }

    /** Deletes the user key; the build key (if any) takes over. False when storage could not be cleared. */
    suspend fun remove(): Boolean {
        load()
        return withContext(NonCancellable) {
            mutex.withLock {
                try {
                    storage.clear()
                } catch (e: Exception) {
                    return@withLock false
                }
                userKey = null
                publish()
                true
            }
        }
    }

    private fun publish() {
        _state.value = TmdbKeyRules.effective(userKey, buildKey)
    }
}
