package it.homecinema.tv.ui.explorer

import it.homecinema.tv.ui.settings.LIST_TIMEOUT_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** Outlives the screens: a read of a failing drive cannot be interrupted, only left behind. */
private val reads = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Runs the blocking [block] on an IO thread; null if it does not end in [LIST_TIMEOUT_MS]. */
suspend fun <T> timedRead(block: () -> T): Result<T>? {
    val read = reads.async { runCatching(block) }
    return withTimeoutOrNull(LIST_TIMEOUT_MS) { read.await() }
}
