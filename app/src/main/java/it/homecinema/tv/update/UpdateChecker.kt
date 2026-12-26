package it.homecinema.tv.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What is kept between launches: one for the device, shared by every profile and the guest. */
interface UpdateStore {
    var automatic: Boolean

    /** Written before the request, so that failures count too. */
    var lastAttemptMs: Long
    var retryAfterMs: Long

    /** The newest tag that can be had; null = never checked. */
    var latestTag: String?
}

data class UpdateState(val automatic: Boolean, val check: CheckState, val status: UpdateStatus)

/** Runs the checks, one at a time. To be called from the thread of [scope]. */
class UpdateChecker(
    private val client: UpdateClient,
    private val store: UpdateStore,
    private val installed: String,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
) {
    private var running = false

    /** Nobody asked for the running check: it ends in silence. */
    private var silent = false

    /** Of this process: when the last good answer arrived. */
    private var goodMs: Long? = null

    private val mutable = MutableStateFlow(snapshot(CheckState.IDLE))
    val state: StateFlow<UpdateState> = mutable.asStateFlow()

    /** The check asked for by hand: it works with the automatic one off. */
    fun checkNow() {
        if (running) {
            silent = false
            return
        }
        val now = clock()
        if (UpdateRules.paused(store.retryAfterMs, now)) {
            publish(CheckState.BUSY)
            return
        }
        if (goodMs?.let { now - it in 0 until UpdateRules.REPEAT_MS } == true) return
        start(now, automatic = false)
    }

    fun checkAutomatically(releaseBuild: Boolean) {
        val now = clock()
        val due = UpdateRules.automaticDue(releaseBuild, store.automatic, store.lastAttemptMs, store.retryAfterMs, now)
        if (!running && due) start(now, automatic = true)
    }

    /** A failed or busy result is old news once the screen is opened again. */
    fun forgetFailure() {
        if (!running) publish(CheckState.IDLE)
    }

    /** Off also forgets the stored result; the times stay, so that off and on again asks nothing extra. */
    fun setAutomatic(on: Boolean) {
        store.automatic = on
        if (!on) {
            store.latestTag = null
            goodMs = null
        }
        publish(if (running) CheckState.RUNNING else CheckState.IDLE)
    }

    private fun start(now: Long, automatic: Boolean) {
        running = true
        silent = automatic
        store.lastAttemptMs = now
        publish(CheckState.RUNNING)
        scope.launch {
            var reply: UpdateReply = UpdateReply.Failed
            try {
                reply = client.latest()
            } finally {
                running = false
                finish(reply)
            }
        }
    }

    private fun finish(reply: UpdateReply) {
        // Turned off while the automatic request was out: its answer is not wanted any more.
        val discard = silent && !store.automatic
        val check = when (reply) {
            is UpdateReply.Release -> {
                if (!discard) {
                    // A release without its APK is still being published: as if it were not there.
                    val newer = UpdateRules.available(reply.version.text, installed) != null
                    store.latestTag = if (newer && !reply.hasApk) installed else reply.version.text
                    goodMs = clock()
                }
                CheckState.IDLE
            }
            is UpdateReply.Busy -> {
                store.retryAfterMs = clock() + UpdateRules.pauseMs(reply.retryAfterS)
                if (silent) CheckState.IDLE else CheckState.BUSY
            }
            UpdateReply.Failed -> if (silent) CheckState.IDLE else CheckState.FAILED
        }
        publish(check)
    }

    private fun publish(check: CheckState) = mutable.update { snapshot(check) }

    private fun snapshot(check: CheckState) =
        UpdateState(store.automatic, check, UpdateRules.status(check, store.latestTag, installed))
}
