package it.homecinema.tv.data.server

import androidx.media3.common.Player
import it.homecinema.tv.source.ServerSource
import it.homecinema.tv.user.UserStateIndex
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserState
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The state of a playback as the server is told it. */
enum class ReportState { PLAYING, PAUSED, STOPPED }

/** The state to report for a Media3 player; null while it says nothing new (idle, or buffering to play). */
fun reportStateOf(playbackState: Int, isPlaying: Boolean, playWhenReady: Boolean): ReportState? = when {
    playbackState == Player.STATE_ENDED -> ReportState.STOPPED
    playbackState == Player.STATE_IDLE -> null
    isPlaying -> ReportState.PLAYING
    !playWhenReady -> ReportState.PAUSED
    // Ready and meant to play, but held back (audio focus): paused. Buffering: nothing changed.
    playbackState == Player.STATE_READY -> ReportState.PAUSED
    else -> null
}

/** What a server said of a file when asked for it, which the reports of its playback need. */
class ReportDetails(val versionKey: String, val sessionId: String?) {
    override fun toString() = "ReportDetails"
}

/** How one type of server is told. The requests return the HTTP status and may throw. */
interface ServerReportSink {
    /** What a server calls the title of the file at [path]; null if the path does not say. */
    fun itemKeyOf(path: String): String?

    /** True if a playback without [ReportDetails] is not to be reported. */
    val needsDetails: Boolean get() = false

    /**
     * [sessionId] is the same for one playback, [versionKey] is that of its [ReportDetails]. [first] is true for
     * the first request of a playback, and of one going on after a stop.
     */
    suspend fun progress(
        source: ServerSource,
        itemKey: String,
        versionKey: String?,
        sessionId: String,
        first: Boolean,
        state: ReportState,
        positionMs: Long,
        durationMs: Long,
    ): Int

    suspend fun mark(source: ServerSource, itemKey: String, watched: Boolean): Int

    /** Forgets where [itemKey] was left. Only for a server whose position is read back. */
    suspend fun clearPosition(source: ServerSource, itemKey: String): Int = 0

    /** True if [error] says the account is no longer accepted: nothing more of that playback is sent. */
    fun isRefusal(error: Exception): Boolean
}

/**
 * What one playback tells its server: every change of state, every seek, and the position every
 * [INTERVAL_MS] while playing or paused. Used from one thread.
 */
class PlaybackReport(
    private val clock: () -> Long,
    private val send: (ReportState, positionMs: Long, durationMs: Long) -> Unit,
) {
    // Null before the first report and after a stop: there is then nothing to stop.
    private var last: ReportState? = null
    private var sentMs = 0L

    // After a stop a pause says nothing new: only playing again is reported.
    private var stopped = false

    /** The player is in [state]. Called again while playing or paused, it sends once the interval has passed. */
    fun update(state: ReportState, positionMs: Long, durationMs: Long) {
        if (state == ReportState.STOPPED) {
            if (last == null) return
            last = null
            stopped = true
            send(state, positionMs, durationMs)
            return
        }
        if (stopped && state != ReportState.PLAYING) return
        stopped = false
        val due = clock() - sentMs >= INTERVAL_MS
        if (state != last || due) emit(state, positionMs, durationMs)
    }

    fun seek(positionMs: Long, durationMs: Long) {
        last?.let { emit(it, positionMs, durationMs) }
    }

    private fun emit(state: ReportState, positionMs: Long, durationMs: Long) {
        last = state
        sentMs = clock()
        send(state, positionMs, durationMs)
    }

    companion object {
        const val INTERVAL_MS = 10_000L
    }
}

/** The refs a mark has to tell the server about: marking watched leaves alone what Kinora already has as watched. */
fun refsToMark(before: UserState, refs: List<MediaRef>, watched: Boolean): List<MediaRef> {
    if (!watched) return refs
    val index = UserStateIndex(before)
    return refs.filterNot(index::isWatched)
}

/**
 * Tells servers what is played and what is marked, one request at a time and in order. Nothing waits for it,
 * and a failure is dropped: playback never depends on it. One per process, so that the end of a playback is sent
 * after its screen is gone.
 *
 * The end of a playback and the marks have longer to get through than progress: an address that no longer answers
 * is given up only after the connection timeout, and another has then to be found. A mark of many titles is sent one
 * at a time, what waits going in between, and is dropped after [MAX_FAILURES] failures in a row.
 *
 * [enabled] says whether a profile reports to a source. It is asked for the profile the playback or the mark
 * belongs to, both when it is queued and when it is sent. The guest has no profile id and never gets here.
 * Nothing is logged.
 */
class PlaybackReporter(
    private val sinkFor: (ServerSource) -> ServerReportSink,
    scope: CoroutineScope,
    private val enabled: (sourceId: String, profileId: String) -> Boolean,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val timeoutMs: Long = TIMEOUT_MS,
    private val finalTimeoutMs: Long = FINAL_TIMEOUT_MS,
) {
    private class Playback(
        val source: ServerSource,
        val profileId: String,
        val itemKey: String,
        details: ReportDetails?,
    ) {
        val versionKey = details?.versionKey
        val sessionId = details?.sessionId ?: UUID.randomUUID().toString()

        /** A request of it has been made since the start or the last stop. Used by the worker only. */
        var announced = false

        /** Something of it has been queued. Guarded by the queue. */
        var started = false

        /** The account was refused: asking again would only be refused again. */
        var refused = false
    }

    private sealed class Job(val source: ServerSource, val profileId: String) {
        /** As [Mark]: one job however many titles, so that a whole show does not fill the queue. */
        class Clear(
            source: ServerSource,
            profileId: String,
            val itemKeys: ArrayDeque<String>,
            val tally: Tally = Tally(),
        ) : Job(source, profileId)

        class Timeline(val playback: Playback, val state: ReportState, val positionMs: Long, val durationMs: Long) :
            Job(playback.source, playback.profileId)

        /** [itemKeys] are those still to be sent. Guarded by the queue, like [tally]. */
        class Mark(
            source: ServerSource,
            profileId: String,
            val itemKeys: ArrayDeque<String>,
            val watched: Boolean,
            val tally: Tally = Tally(),
        ) : Job(source, profileId)
    }

    /** The failures in a row of one mark, shared by the parts it has been split into. */
    private class Tally {
        var failures = 0
    }

    private val queue = ArrayDeque<Job>() // guarded by itself
    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (signal in wake) {
                while (true) run(synchronized(queue) { queue.removeFirstOrNull() } ?: break)
            }
        }
    }

    /** Whether [profileId] tells the source what it watches. */
    fun reports(sourceId: String, profileId: String): Boolean = enabled(sourceId, profileId)

    /** For one playback of the file at [path]; null if this profile reports nothing about it. */
    fun playback(
        source: ServerSource,
        path: String,
        profileId: String,
        details: ReportDetails? = null,
    ): PlaybackReport? {
        val sink = sinkFor(source)
        if (sink.needsDetails && details == null) return null
        val itemKey = sink.itemKeyOf(path) ?: return null
        if (!enabled(source.id, profileId)) return null
        val playback = Playback(source, profileId, itemKey, details)
        return PlaybackReport(clock) { state, position, duration ->
            add(Job.Timeline(playback, state, position, duration))
        }
    }

    /** Titles marked by hand. */
    fun setWatched(source: ServerSource, profileId: String, itemKeys: List<String>, watched: Boolean) {
        if (itemKeys.isEmpty()) return
        add(Job.Mark(source, profileId, ArrayDeque(itemKeys), watched))
    }

    /** Progress removed by hand. It waits its turn, after the end of a playback, and replaces nothing. */
    fun clearPositions(source: ServerSource, profileId: String, itemKeys: List<String>) {
        if (itemKeys.isEmpty()) return
        add(Job.Clear(source, profileId, ArrayDeque(itemKeys)))
    }

    private fun add(job: Job) {
        if (!enabled(job.source.id, job.profileId)) return
        synchronized(queue) {
            // What still waits about the same playback is out of date; its end is not.
            if (job is Job.Timeline) {
                queue.removeAll {
                    it is Job.Timeline && it.playback === job.playback && it.state != ReportState.STOPPED
                }
            }
            // A newer mark of a title replaces the one still waiting, which would otherwise be sent after it.
            if (job is Job.Mark) {
                queue.removeAll {
                    it is Job.Mark && it.source.id == job.source.id &&
                        it.itemKeys.removeAll(job.itemKeys.toSet()) && it.itemKeys.isEmpty()
                }
            }
            // A mark still waiting for the title now being played goes out first: sent later, it would clear the
            // resume point this playback leaves.
            if (job is Job.Timeline && !job.playback.started) {
                job.playback.started = true
                sendNext(job.source.id, job.playback.itemKey)
                clearNext(job.source.id, listOfNotNull(job.playback.itemKey, job.playback.versionKey))
            }
            queue.addLast(job)
            // A server that does not answer must not make the queue grow: progress goes first, then marks.
            while (queue.size > MAX_PENDING) {
                var spare = queue.indexOfFirst { it is Job.Timeline && it.state != ReportState.STOPPED }
                if (spare < 0) spare = queue.indexOfFirst { it is Job.Mark || it is Job.Clear }
                queue.removeAt(spare.coerceAtLeast(0))
            }
        }
        wake.trySend(Unit)
    }

    /** Splits [itemKey] off the mark it waits in, to the end of the queue. Called with the queue held. */
    private fun sendNext(sourceId: String, itemKey: String) {
        val mark = queue.filterIsInstance<Job.Mark>()
            .firstOrNull { it.source.id == sourceId && itemKey in it.itemKeys } ?: return
        mark.itemKeys.remove(itemKey)
        if (mark.itemKeys.isEmpty()) queue.remove(mark)
        queue.addLast(
            Job.Mark(mark.source, mark.profileId, ArrayDeque(listOf(itemKey)), mark.watched, mark.tally),
        )
    }

    /**
     * As [sendNext], for the positions of [itemKeys] still waiting to be removed: sent later, they would remove
     * what this playback leaves. Called with the queue held.
     */
    private fun clearNext(sourceId: String, itemKeys: List<String>) {
        val waiting = queue.filterIsInstance<Job.Clear>()
            .filter { it.source.id == sourceId && it.itemKeys.any(itemKeys::contains) }
        for (clear in waiting) {
            val now = clear.itemKeys.filter(itemKeys::contains)
            clear.itemKeys.removeAll(now.toSet())
            if (clear.itemKeys.isEmpty()) queue.remove(clear)
            // One job each: what is left of a job goes to the end of the queue, behind the playback.
            now.forEach { queue.addLast(Job.Clear(clear.source, clear.profileId, ArrayDeque(listOf(it)), clear.tally)) }
        }
    }

    private suspend fun run(job: Job) {
        when (job) {
            is Job.Timeline -> {
                val playback = job.playback
                if (playback.refused || !enabled(job.source.id, job.profileId)) return
                val sink = sinkFor(job.source)
                val last = job.state == ReportState.STOPPED
                val refused = { e: Exception -> if (sink.isRefusal(e)) playback.refused = true }
                // Set before asking: a first request that may have arrived is not made again.
                val first = !playback.announced
                playback.announced = !last
                attempt(if (last) finalTimeoutMs else timeoutMs, refused) {
                    sink.progress(
                        job.source, playback.itemKey, playback.versionKey, playback.sessionId, first,
                        job.state, job.positionMs, job.durationMs,
                    )
                }
            }
            is Job.Mark -> mark(job)
            is Job.Clear -> clear(job)
        }
    }

    /** As [mark], for positions to be removed. */
    private suspend fun clear(job: Job.Clear) {
        if (!enabled(job.source.id, job.profileId)) return
        val itemKey = synchronized(queue) {
            job.itemKeys.removeFirstOrNull().also { if (job.itemKeys.isNotEmpty()) queue.addLast(job) }
        } ?: return
        val answered = attempt(finalTimeoutMs, {}) { sinkFor(job.source).clearPosition(job.source, itemKey) }
        synchronized(queue) {
            val tally = job.tally
            tally.failures = if (answered) 0 else tally.failures + 1
            if (tally.failures >= MAX_FAILURES) queue.removeAll { it is Job.Clear && it.tally === tally }
        }
    }

    /** Sends one title of [job]. The rest goes back in the queue first, where a newer mark can still replace it. */
    private suspend fun mark(job: Job.Mark) {
        if (!enabled(job.source.id, job.profileId)) return
        val itemKey = synchronized(queue) {
            job.itemKeys.removeFirstOrNull().also { if (job.itemKeys.isNotEmpty()) queue.addLast(job) }
        } ?: return
        val answered = attempt(finalTimeoutMs, {}) { sinkFor(job.source).mark(job.source, itemKey, job.watched) }
        synchronized(queue) {
            val tally = job.tally
            tally.failures = if (answered) 0 else tally.failures + 1
            if (tally.failures >= MAX_FAILURES) queue.removeAll { it is Job.Mark && it.tally === tally }
        }
    }

    /** False if no answer was had in time. */
    private suspend fun attempt(
        timeout: Long,
        onFailure: (Exception) -> Unit,
        request: suspend () -> Int,
    ): Boolean = try {
        withTimeoutOrNull(timeout) { request() } != null
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive() // only the end of the reporter itself stops it
        onFailure(e)
        false
    }

    override fun toString() = "PlaybackReporter"

    companion object {
        const val TIMEOUT_MS = 10_000L
        const val FINAL_TIMEOUT_MS = 30_000L
        const val MAX_PENDING = 32
        const val MAX_FAILURES = 2
    }
}
