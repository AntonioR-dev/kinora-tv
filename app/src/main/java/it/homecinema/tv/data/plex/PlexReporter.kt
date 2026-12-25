package it.homecinema.tv.data.plex

import androidx.media3.common.Player
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.user.UserStateIndex
import it.homecinema.tv.user.model.MediaKeys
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
enum class PlexState(val wire: String) { PLAYING("playing"), PAUSED("paused"), STOPPED("stopped") }

/** The state to report for a Media3 player; null while it says nothing new (idle, or buffering to play). */
fun plexStateOf(playbackState: Int, isPlaying: Boolean, playWhenReady: Boolean): PlexState? = when {
    playbackState == Player.STATE_ENDED -> PlexState.STOPPED
    playbackState == Player.STATE_IDLE -> null
    isPlaying -> PlexState.PLAYING
    !playWhenReady -> PlexState.PAUSED
    // Ready and meant to play, but held back (audio focus): paused. Buffering: nothing changed.
    playbackState == Player.STATE_READY -> PlexState.PAUSED
    else -> null
}

/** The item behind a library path, `plex/<ratingKey>/<partId>/<file name>`. */
fun plexRatingKey(path: String): String? {
    val parts = path.split('/')
    return parts.getOrNull(1)?.takeIf { parts.size >= 4 && parts[0] == "plex" && it.isNotEmpty() }
}

/** The items of the server behind [refs]: every version of each movie or episode, not only the one shown. */
fun plexRatingKeys(library: Library, refs: List<MediaRef>): List<String> {
    val wanted = refs.mapTo(HashSet()) { it.mediaKey }
    val movies = library.movies.filter { MediaKeys.movie(it.key) in wanted }.flatMap { it.files }
    val episodes = library.shows.flatMap { show ->
        show.episodes.filter { MediaKeys.episode(show.key, it.season, it.episode, it.file.path) in wanted }
            .map { it.file }
    }
    return (movies + episodes).mapNotNull { plexRatingKey(it.path) }.distinct()
}

/** Where the reports go. Both return the HTTP status and may throw. */
interface PlexReportSink {
    /** [last]: the end of a playback, worth a second attempt. */
    suspend fun timeline(source: PlexSource, query: Map<String, String>, sessionId: String, last: Boolean): Int

    suspend fun mark(source: PlexSource, ratingKey: String, watched: Boolean): Int
}

class PlexSessionSink(private val session: () -> PlexSession) : PlexReportSink {
    override suspend fun timeline(source: PlexSource, query: Map<String, String>, sessionId: String, last: Boolean): Int {
        val path = listOf(":", "timeline")
        val connections = session()
        return if (last) {
            connections.command(source, PlexMethod.POST, path, query, sessionId).code
        } else {
            connections.commandOnce(source, PlexMethod.POST, path, query, sessionId).code
        }
    }

    override suspend fun mark(source: PlexSource, ratingKey: String, watched: Boolean): Int = session().command(
        source,
        PlexMethod.PUT,
        listOf(":", if (watched) "scrobble" else "unscrobble"),
        mapOf("identifier" to "com.plexapp.plugins.library", "key" to ratingKey),
    ).code
}

/**
 * What one playback tells its server: every change of state, every seek, and the position every
 * [INTERVAL_MS] while playing or paused. Used from one thread.
 */
class PlaybackReport(
    private val clock: () -> Long,
    private val send: (PlexState, positionMs: Long, durationMs: Long) -> Unit,
) {
    // Null before the first report and after a stop: there is then nothing to stop.
    private var last: PlexState? = null
    private var sentMs = 0L

    // After a stop a pause says nothing new: only playing again is reported.
    private var stopped = false

    /** The player is in [state]. Called again while playing or paused, it sends once the interval has passed. */
    fun update(state: PlexState, positionMs: Long, durationMs: Long) {
        if (state == PlexState.STOPPED) {
            if (last == null) return
            last = null
            stopped = true
            send(state, positionMs, durationMs)
            return
        }
        if (stopped && state != PlexState.PLAYING) return
        stopped = false
        val due = clock() - sentMs >= INTERVAL_MS
        if (state != last || due) emit(state, positionMs, durationMs)
    }

    fun seek(positionMs: Long, durationMs: Long) {
        last?.let { emit(it, positionMs, durationMs) }
    }

    private fun emit(state: PlexState, positionMs: Long, durationMs: Long) {
        last = state
        sentMs = clock()
        send(state, positionMs, durationMs)
    }

    companion object {
        const val INTERVAL_MS = 10_000L
    }
}

/** The refs a mark has to tell the server about: marking watched leaves alone what Kinora already has as watched. */
fun plexRefsToMark(before: UserState, refs: List<MediaRef>, watched: Boolean): List<MediaRef> {
    if (!watched) return refs
    val index = UserStateIndex(before)
    return refs.filterNot(index::isWatched)
}

/**
 * Tells Plex servers what is played and what is marked, one request at a time and in order. Nothing waits for it,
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
class PlexReporter(
    private val sink: PlexReportSink,
    scope: CoroutineScope,
    private val enabled: (sourceId: String, profileId: String) -> Boolean,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val timeoutMs: Long = TIMEOUT_MS,
    private val finalTimeoutMs: Long = FINAL_TIMEOUT_MS,
) {
    private class Playback(val source: PlexSource, val profileId: String, val ratingKey: String) {
        val sessionId = UUID.randomUUID().toString()

        /** Something of it has been queued. Guarded by the queue. */
        var started = false

        /** The account was refused: asking again would only ask plex.tv again. */
        var refused = false
    }

    private sealed class Job(val source: PlexSource, val profileId: String) {
        class Timeline(val playback: Playback, val state: PlexState, val positionMs: Long, val durationMs: Long) :
            Job(playback.source, playback.profileId)

        /** [ratingKeys] are those still to be sent. Guarded by the queue, like [tally]. */
        class Mark(
            source: PlexSource,
            profileId: String,
            val ratingKeys: ArrayDeque<String>,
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

    /** For one playback of the file at [path]; null if this profile reports nothing about it. */
    fun playback(source: PlexSource, path: String, profileId: String): PlaybackReport? {
        val ratingKey = plexRatingKey(path) ?: return null
        if (!enabled(source.id, profileId)) return null
        val playback = Playback(source, profileId, ratingKey)
        return PlaybackReport(clock) { state, position, duration ->
            add(Job.Timeline(playback, state, position, duration))
        }
    }

    /** Titles marked by hand. */
    fun setWatched(source: PlexSource, profileId: String, ratingKeys: List<String>, watched: Boolean) {
        if (ratingKeys.isEmpty()) return
        add(Job.Mark(source, profileId, ArrayDeque(ratingKeys), watched))
    }

    private fun add(job: Job) {
        if (!enabled(job.source.id, job.profileId)) return
        synchronized(queue) {
            // What still waits about the same playback is out of date; its end is not.
            if (job is Job.Timeline) {
                queue.removeAll { it is Job.Timeline && it.playback === job.playback && it.state != PlexState.STOPPED }
            }
            // A newer mark of a title replaces the one still waiting, which would otherwise be sent after it.
            if (job is Job.Mark) {
                queue.removeAll {
                    it is Job.Mark && it.source.id == job.source.id &&
                        it.ratingKeys.removeAll(job.ratingKeys.toSet()) && it.ratingKeys.isEmpty()
                }
            }
            // A mark still waiting for the title now being played goes out first: sent later, it would clear the
            // resume point this playback leaves.
            if (job is Job.Timeline && !job.playback.started) {
                job.playback.started = true
                sendNext(job.source.id, job.playback.ratingKey)
            }
            queue.addLast(job)
            // A server that does not answer must not make the queue grow: progress goes first, then marks.
            while (queue.size > MAX_PENDING) {
                var spare = queue.indexOfFirst { it is Job.Timeline && it.state != PlexState.STOPPED }
                if (spare < 0) spare = queue.indexOfFirst { it is Job.Mark }
                queue.removeAt(spare.coerceAtLeast(0))
            }
        }
        wake.trySend(Unit)
    }

    /** Splits [ratingKey] off the mark it waits in, to the end of the queue. Called with the queue held. */
    private fun sendNext(sourceId: String, ratingKey: String) {
        val mark = queue.filterIsInstance<Job.Mark>()
            .firstOrNull { it.source.id == sourceId && ratingKey in it.ratingKeys } ?: return
        mark.ratingKeys.remove(ratingKey)
        if (mark.ratingKeys.isEmpty()) queue.remove(mark)
        queue.addLast(
            Job.Mark(mark.source, mark.profileId, ArrayDeque(listOf(ratingKey)), mark.watched, mark.tally),
        )
    }

    private suspend fun run(job: Job) {
        when (job) {
            is Job.Timeline -> {
                val playback = job.playback
                if (playback.refused || !enabled(job.source.id, job.profileId)) return
                val query = mapOf(
                    "ratingKey" to playback.ratingKey,
                    "key" to "/library/metadata/${playback.ratingKey}",
                    "state" to job.state.wire,
                    "time" to job.positionMs.toString(),
                    "duration" to job.durationMs.toString(),
                )
                val last = job.state == PlexState.STOPPED
                attempt(if (last) finalTimeoutMs else timeoutMs, { playback.refused = true }) {
                    sink.timeline(job.source, query, playback.sessionId, last)
                }
            }
            is Job.Mark -> mark(job)
        }
    }

    /** Sends one title of [job]. The rest goes back in the queue first, where a newer mark can still replace it. */
    private suspend fun mark(job: Job.Mark) {
        if (!enabled(job.source.id, job.profileId)) return
        val ratingKey = synchronized(queue) {
            job.ratingKeys.removeFirstOrNull().also { if (job.ratingKeys.isNotEmpty()) queue.addLast(job) }
        } ?: return
        val answered = attempt(finalTimeoutMs, {}) { sink.mark(job.source, ratingKey, job.watched) }
        synchronized(queue) {
            val tally = job.tally
            tally.failures = if (answered) 0 else tally.failures + 1
            if (tally.failures >= MAX_FAILURES) queue.removeAll { it is Job.Mark && it.tally === tally }
        }
    }

    /** False if no answer was had in time. */
    private suspend fun attempt(timeout: Long, onRefused: () -> Unit, request: suspend () -> Int): Boolean = try {
        withTimeoutOrNull(timeout) { request() } != null
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive() // only the end of the reporter itself stops it
        if (e is PlexException && e.kind == PlexException.Kind.UNAUTHORIZED) onRefused()
        false
    }

    override fun toString() = "PlexReporter"

    companion object {
        const val TIMEOUT_MS = 10_000L
        const val FINAL_TIMEOUT_MS = 30_000L
        const val MAX_PENDING = 32
        const val MAX_FAILURES = 2
    }
}
