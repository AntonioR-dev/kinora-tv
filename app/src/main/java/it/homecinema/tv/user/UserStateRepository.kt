package it.homecinema.tv.user

import it.homecinema.tv.library.model.Library
import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.Hidden
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Used by the player to resume and save the position. */
interface PlaybackStateStore {
    fun progressOf(mediaKey: String): Progress?

    /** Applies [WatchRules]: ignore, save the progress or mark as watched. */
    fun reportPosition(ref: MediaRef, positionMs: Long, durationMs: Long)

    fun clearProgress(mediaKey: String)
}

/**
 * In-memory user state with batched saving. Every change is published immediately on [state];
 * the write to disk starts [SAVE_DELAY_MS] after the first unsaved change and writes the most recent
 * state (later changes inside the window do not move the deadline).
 *
 * Nothing is ever written before loading has finished: changes made earlier are applied on top of the
 * loaded state, with the time and the choice (add/remove) decided at the moment of the command.
 */
class UserStateRepository(
    private val store: UserStateStore,
    private val scope: CoroutineScope,
    /** Written in the state of a profile that has no file yet. */
    private val profileId: String = JsonUserStateStore.DEFAULT_PROFILE,
    private val clock: () -> Long = System::currentTimeMillis,
) : PlaybackStateStore {
    private enum class Phase { LOADING, READY, READ_ONLY }

    private val lock = Any()
    private val _state = MutableStateFlow(UserState(profileId = profileId))
    val state: StateFlow<UserState> = _state.asStateFlow()

    private val started = AtomicBoolean(false)
    private var phase = Phase.LOADING // under lock
    private val pending = ArrayList<(UserState) -> UserState>() // under lock, only in LOADING
    private var changeCount = 0L // under lock
    private var saveJob: Job? = null // under lock
    private var closed = false // under lock
    private var alignTo: Library? = null // under lock: the library still to align with

    private val writeMutex = Mutex()
    private var savedCount = 0L // under writeMutex

    /** Loads from the store (only once). Missing or unreadable file: empty state. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            val loaded = try {
                store.load() ?: UserState(profileId = profileId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // outside the contract: no writes, so as not to overwrite a file that may be good
            }
            val needsSave = synchronized(lock) {
                val base = loaded ?: UserState(profileId = profileId)
                _state.value = pending.fold(base) { s, op -> op(s) }
                pending.clear()
                phase = if (loaded == null) Phase.READ_ONLY else Phase.READY
                phase == Phase.READY && changeCount > 0
            }
            if (needsSave) scheduleSave()
            applyAlignment()
        }
    }

    /**
     * Brings the TMDb ids of the history up to date with [library] (see [alignedWith]); before the state is
     * loaded, as soon as it is. Nothing is written when nothing changes.
     */
    fun align(library: Library) {
        synchronized(lock) {
            alignTo = library
            if (phase == Phase.LOADING) return
        }
        applyAlignment()
    }

    /** Computed outside the lock, which the player takes too; again if the state or the library changed. */
    private fun applyAlignment() {
        while (true) {
            val (before, library) = synchronized(lock) { _state.value to (alignTo ?: return) }
            val next = before.alignedWith(library)
            val schedule = synchronized(lock) {
                when {
                    _state.value !== before || alignTo !== library -> null
                    else -> {
                        alignTo = null
                        if (next === before) {
                            false
                        } else {
                            _state.value = next
                            changeCount++
                            phase == Phase.READY
                        }
                    }
                }
            } ?: continue
            if (schedule) scheduleSave()
            return
        }
    }

    /** Adds or removes the item from the favorites (movie or show; an episode counts for its show). */
    fun toggleFavorite(ref: MediaRef) {
        val now = clock()
        val type = favoriteType(ref.type)
        val remove = UserStateIndex(_state.value).isFavorite(ref)
        mutate { s ->
            val id = favoriteIdentityOf(type, ref.tmdbId)
            val without = s.favorites.filter { (key, fav) ->
                key != ref.itemKey && (id == null || favoriteIdentityOf(fav.type, fav.tmdbId) != id)
            }
            if (remove) {
                s.copy(favorites = without)
            } else {
                s.copy(favorites = without + (ref.itemKey to Favorite(type, ref.tmdbId, now)))
            }
        }
    }

    /** Hides the movie or show [itemKey] from browsing; [tmdbId] only of a sure match. Its history stays. */
    fun hide(itemKey: String, type: UserMediaType, tmdbId: Int?, title: String, year: Int?) {
        val now = clock()
        mutate { it.copy(hidden = it.hidden + (itemKey to Hidden(type, tmdbId, title, year, now))) }
    }

    /** Shows again: removes the hidden entries of [keys]. */
    fun unhide(keys: Set<String>) {
        mutate { s -> if (keys.none { it in s.hidden }) s else s.copy(hidden = s.hidden - keys) }
    }

    /** `true`: marks as watched and removes the progress entries; `false`: removes the mark (progress entries stay). */
    fun setWatched(refs: List<MediaRef>, watched: Boolean) {
        if (refs.isEmpty()) return
        val now = clock()
        mutate { s ->
            var w = s.watched
            var p = s.progress
            for (ref in refs) {
                w = w.withoutRef(ref) { it.identity() }
                if (watched) {
                    w = w + (ref.mediaKey to Watched(ref.type, ref.tmdbId, ref.season, ref.episode, now))
                    p = p.withoutRef(ref) { it.identity() }
                }
            }
            s.copy(watched = w, progress = p)
        }
    }

    /**
     * Called from `MainActivity.onStop`: immediately writes whatever is not yet saved. The write is not
     * interrupted if the caller is cancelled (e.g. `lifecycleScope` destroyed right after `onStop`).
     */
    suspend fun flush() {
        synchronized(lock) {
            saveJob?.cancel()
            saveJob = null
        }
        withContext(NonCancellable) { writeNow() }
    }

    /**
     * Drops the pending save without writing it and stops all later writes, then waits for a write already
     * in progress: afterwards the state file can be deleted. For a deleted profile.
     */
    suspend fun close() {
        synchronized(lock) {
            closed = true
            saveJob?.cancel()
            saveJob = null
        }
        writeMutex.withLock { }
    }

    override fun progressOf(mediaKey: String): Progress? = _state.value.progress[mediaKey]

    override fun reportPosition(ref: MediaRef, positionMs: Long, durationMs: Long) {
        val outcome = WatchRules.onPosition(positionMs, durationMs)
        if (outcome == WatchRules.Outcome.Ignore) return
        val now = clock()
        mutate { s ->
            val p = s.progress.withoutRef(ref) { it.identity() }
            when (outcome) {
                is WatchRules.Outcome.Keep -> s.copy(
                    progress = p + (ref.mediaKey to Progress(
                        type = ref.type, itemKey = ref.itemKey, tmdbId = ref.tmdbId, season = ref.season,
                        episode = ref.episode, positionMs = outcome.positionMs, durationMs = durationMs,
                        updatedMs = now,
                    )),
                )
                WatchRules.Outcome.Watched -> s.copy(
                    progress = p,
                    watched = s.watched.withoutRef(ref) { it.identity() } +
                        (ref.mediaKey to Watched(ref.type, ref.tmdbId, ref.season, ref.episode, now)),
                )
                WatchRules.Outcome.Ignore -> s
            }
        }
    }

    /** [reportPosition] for a file outside the library ([key] = `MediaKeys.file`). */
    fun reportFilePosition(key: String, positionMs: Long, durationMs: Long) {
        val now = clock()
        mutate { it.withFilePosition(key, positionMs, durationMs, now) }
    }

    /** Remembers the audio language and subtitles chosen for a movie or show, or for a file outside the library. */
    fun setTracks(itemKey: String, choice: TrackChoice) {
        mutate { it.withTracks(itemKey, choice) }
    }

    override fun clearProgress(mediaKey: String) {
        if (mediaKey !in _state.value.progress) return
        mutate { s -> s.copy(progress = s.progress - mediaKey) }
    }

    /** Applies [op] immediately to the published state; while loading it remembers it to reapply it to the loaded state. */
    private fun mutate(op: (UserState) -> UserState) {
        val schedule = synchronized(lock) {
            val next = op(_state.value)
            // While loading, also remember what does not change the empty state: it may change the loaded one.
            if (phase == Phase.LOADING) pending += op else if (next == _state.value) return
            _state.value = next
            changeCount++
            phase == Phase.READY
        }
        if (schedule) scheduleSave()
    }

    private fun scheduleSave() {
        synchronized(lock) {
            if (closed || saveJob?.isActive == true) return
            saveJob = scope.launch {
                delay(SAVE_DELAY_MS)
                try {
                    writeNow()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // It stays unsaved: the next change or flush() retries.
                }
            }
        }
    }

    private suspend fun writeNow() {
        writeMutex.withLock {
            val (snapshot, count) = synchronized(lock) {
                if (closed || phase != Phase.READY) return
                _state.value to changeCount
            }
            if (count == savedCount) return
            store.save(snapshot)
            savedCount = count
        }
    }

    /** Removes the entry with the reference's key and those with the same TMDb identity (old keys). */
    private inline fun <V> Map<String, V>.withoutRef(ref: MediaRef, identity: (V) -> StateIdentity?): Map<String, V> {
        val id = identityOf(ref)
        return filter { (key, v) -> key != ref.mediaKey && (id == null || identity(v) != id) }
    }

    companion object {
        const val SAVE_DELAY_MS = 500L
    }
}
