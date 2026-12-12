package it.homecinema.tv.library.tmdb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/** Where the key in use comes from. */
enum class KeySource { USER, BUILD, NONE }

/**
 * The key the app uses right now and its origin. The credential never exposes its value
 * (see [TmdbCredential]), so printing this class is safe.
 */
data class EffectiveKey(val credential: TmdbCredential?, val source: KeySource)

/** Shape of a key typed by the user. */
enum class KeyFormat { V3, V4, INVALID }

/** Outcome of a live check against TMDb. */
enum class KeyCheck { VALID, INVALID, UNREACHABLE }

/** Pure rules about TMDb keys: precedence, format and mapping of a check outcome. */
object TmdbKeyRules {
    private val V3_PATTERN = Regex("^[0-9a-fA-F]{32}$")
    private const val V4_PREFIX = "eyJ"
    private const val V4_MIN_LENGTH = 100

    /**
     * The key typed by the user always wins over the one baked into the build. A user key that was
     * rejected later never falls back to the build key: the user's choice stays in force.
     */
    fun effective(userKey: String?, buildKey: String): EffectiveKey {
        TmdbCredential.from(userKey)?.let { return EffectiveKey(it, KeySource.USER) }
        TmdbCredential.from(buildKey)?.let { return EffectiveKey(it, KeySource.BUILD) }
        return EffectiveKey(null, KeySource.NONE)
    }

    /**
     * V3: 32 hexadecimal characters. V4: a JWT-like token (starts with "eyJ", exactly two dots, printable
     * ASCII without spaces, at least 100 characters). Surrounding whitespace is ignored.
     *
     * Rejecting anything else also keeps non-ASCII characters out of the Authorization header, where
     * they would make the HTTP layer throw and show up as a bogus "unreachable".
     */
    fun validateFormat(raw: String): KeyFormat {
        val key = raw.trim()
        return when {
            V3_PATTERN.matches(key) -> KeyFormat.V3
            key.startsWith(V4_PREFIX) &&
                key.length >= V4_MIN_LENGTH &&
                key.count { it == '.' } == 2 &&
                key.all { it.code in 0x21..0x7E } -> KeyFormat.V4
            else -> KeyFormat.INVALID
        }
    }

    /**
     * Maps the failure of a ping (null = success) to a [KeyCheck]. A plain cancellation of the caller is
     * rethrown; a timeout counts as unreachable.
     */
    fun checkOf(error: Throwable?): KeyCheck = when (error) {
        null -> KeyCheck.VALID
        is TmdbException.Unauthorized -> KeyCheck.INVALID
        is TimeoutCancellationException -> KeyCheck.UNREACHABLE
        is CancellationException -> throw error
        else -> KeyCheck.UNREACHABLE
    }

    /** Runs [call] under [timeoutMs] and turns its outcome into a [KeyCheck]. */
    suspend fun check(timeoutMs: Long, call: suspend () -> Unit): KeyCheck =
        try {
            withTimeout(timeoutMs) { call() }
            KeyCheck.VALID
        } catch (e: Exception) {
            checkOf(e)
        }
}
