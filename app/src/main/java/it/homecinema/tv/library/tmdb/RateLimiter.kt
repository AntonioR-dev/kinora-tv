package it.homecinema.tv.library.tmdb

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sliding window of 1 second: at most [permitsPerSecond] permits in any second.
 * [nanoClock] and [sleeper] (milliseconds) can be injected for tests.
 */
class RateLimiter(
    private val permitsPerSecond: Int,
    private val nanoClock: () -> Long = System::nanoTime,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) {
    init {
        require(permitsPerSecond > 0) { "permitsPerSecond must be positive" }
    }

    private val mutex = Mutex()
    private val stamps = ArrayDeque<Long>()

    suspend fun acquire() {
        mutex.withLock {
            while (true) {
                val now = nanoClock()
                while (stamps.isNotEmpty() && now - stamps.first() >= WINDOW_NS) stamps.removeFirst()
                if (stamps.size < permitsPerSecond) {
                    stamps.addLast(now)
                    return
                }
                val waitNs = WINDOW_NS - (now - stamps.first())
                sleeper((waitNs + 999_999) / 1_000_000)
            }
        }
    }

    private companion object {
        const val WINDOW_NS = 1_000_000_000L
    }
}
