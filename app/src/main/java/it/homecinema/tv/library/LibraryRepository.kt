package it.homecinema.tv.library

import android.util.Log
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.parse.FolderClassifier
import it.homecinema.tv.library.scan.SmbWalker
import it.homecinema.tv.library.store.LibraryMerger
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** SHA-256 of the lowercased "host/share/folder", first 16 hexadecimal characters. Never the user name or the password. */
fun sourceIdOf(server: SmbServer): String {
    val text = "${server.host}/${server.share}/${server.folder}".lowercase(Locale.ROOT)
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val hex = StringBuilder(16)
    for (i in 0 until 8) hex.append("%02x".format(digest[i].toInt() and 0xff))
    return hex.toString()
}

/**
 * Keeps the library in memory and on disk and drives its refresh (docs/LIBRARY_PLAN.md §1.4):
 * SMB walk, classification, merge, save, TMDb matching.
 * No log contains a URL, key, host, user name or password.
 */
class LibraryRepository(
    private val store: LibraryStore,
    private val listerFor: (SmbServer) -> RemoteLister,
    private val enricher: MetadataEnricher,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val currentYear: () -> Int,
    /** TMDb availability before the first matching (NO_KEY when there is no key). */
    initialTmdb: TmdbAvailability = TmdbAvailability.AVAILABLE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Called (on [ioDispatcher]) after the first successful refresh of the session; only for debug diagnostics. */
    private val afterFirstSuccess: ((SmbServer) -> Unit)? = null,
) {
    private val _library = MutableStateFlow<Library?>(null)
    val library: StateFlow<Library?> = _library.asStateFlow()

    private val _status = MutableStateFlow<ScanStatus>(ScanStatus.Idle)
    val status: StateFlow<ScanStatus> = _status.asStateFlow()

    private val _tmdb = MutableStateFlow(initialTmdb)
    val tmdb: StateFlow<TmdbAvailability> = _tmdb.asStateFlow()

    /** Serializes every disk write and every publication; together with [epoch] it discards the results of a refresh superseded by clear(). */
    private val stateLock = Mutex()
    private val epochLock = Any()
    private var epoch = 0
    private var current: Job? = null
    /** True while [current] is a rematch (a refresh preempts it, see [refresh]). Guarded by [epochLock]. */
    private var currentIsRematch = false
    private var lastServer: SmbServer? = null

    /** A rematch requested while a refresh or another rematch was running; run when that one ends. Written under [epochLock]. */
    private val pendingRematch = AtomicBoolean(false)

    @Volatile private var lastAttemptMs = 0L
    private val started = AtomicBoolean(false)

    /** True once [start] has run in this process (it survives activity recreation). */
    val isStarted: Boolean get() = started.get()
    private val firstSuccessDone = AtomicBoolean(false)

    /**
     * Publishes `Scanning` right away (no flash of "no movies"), reads the library from disk and publishes it,
     * then, if there is a folder, starts [refresh]. Only once per process: a second call
     * (for example after the activity is recreated) does nothing.
     */
    fun start(server: SmbServer?) {
        if (!started.compareAndSet(false, true)) return
        if (server != null) {
            synchronized(epochLock) { lastServer = server }
            _status.value = ScanStatus.Scanning(0)
        }
        val myEpoch = synchronized(epochLock) { epoch }
        scope.launch {
            val saved = try {
                store.load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("reading the store failed: ${e.javaClass.simpleName}")
                null
            }
            // A library from another folder is not shown: the refresh will replace it.
            // In the profile's language even if the folder cannot be reached later.
            val usable = saved?.takeIf { server == null || it.sourceId == sourceIdOf(server) }
                ?.let { enricher.localize(it) }
            if (usable != null) {
                stateLock.withLock {
                    if (epochNow() == myEpoch && _library.value == null) _library.value = usable
                }
                log("saved library: movies=${usable.movies.size} shows=${usable.shows.size}")
            }
            if (server != null) refresh(server) else _status.value = ScanStatus.Idle
        }
    }

    /**
     * Refreshes the library. If a refresh is already running the new one is ignored (it returns an already completed Job).
     * A running rematch, on the other hand, is cancelled and replaced: the refresh re-matches all the
     * NO_KEY/PENDING/ERROR items anyway, and it may concern a different folder.
     * [force] also retries the NOT_FOUND and ERROR items.
     */
    fun refresh(server: SmbServer, force: Boolean = false): Job = synchronized(epochLock) {
        val running = current
        if (running?.isActive == true) {
            if (!currentIsRematch) return@synchronized DONE
            running.cancel()
            pendingRematch.set(false)
        }
        lastServer = server
        val myEpoch = epoch
        currentIsRematch = false
        scope.launch { runRefresh(server, force, myEpoch) }.also { current = it }
    }

    /**
     * Re-runs TMDb matching on the library already in memory, without scanning SMB again. Used after the
     * user saves a TMDb key: items parked as NO_KEY (or pending or failed) are matched with the new key.
     *
     * If a refresh or another rematch is running, this one is queued and runs right after it (it is not
     * dropped like [refresh]: a refresh publishes its own merged library and would overwrite a concurrent
     * rematch). The running job finishes with the key it started with; the queued rematch uses the new one.
     * Returns the job that is running now (or the new one). Does nothing without a library in memory.
     *
     * [cancelRunning]: a running REMATCH is cancelled and replaced (like [refresh] does) instead of being waited for,
     * because it would finish with an outdated setting (metadata language changed). A running refresh is still
     * waited for: the queued rematch starts right after it.
     */
    fun rematch(cancelRunning: Boolean = false): Job = synchronized(epochLock) {
        val running = current
        if (running?.isActive == true) {
            if (!(cancelRunning && currentIsRematch)) {
                pendingRematch.set(true)
                return@synchronized running
            }
            running.cancel()
            pendingRematch.set(false)
        }
        val myEpoch = epoch
        currentIsRematch = true
        scope.launch { runRematch(myEpoch) }.also { current = it }
    }

    /** Publishes a TMDb availability decided outside a run (key saved, removed or verified in Settings). */
    fun setTmdbAvailability(value: TmdbAvailability) {
        _tmdb.value = value
    }

    /**
     * For `MainActivity.onStart`: refreshes only if the last attempt or the last scan is older than
     * [maxAgeMs]. Without a folder already started (first launch) it does nothing: [start] takes care of that.
     */
    fun refreshIfStale(maxAgeMs: Long = STALE_MS): Job? {
        val server = synchronized(epochLock) { lastServer } ?: return null
        val last = maxOf(_library.value?.lastScanMs ?: 0L, lastAttemptMs)
        if (clock() - last < maxAgeMs) return null
        return refresh(server)
    }

    /** "Remove folder": stops the running refresh, deletes the store and empties the library and the status. */
    fun clear(): Job {
        val myEpoch: Int
        synchronized(epochLock) {
            myEpoch = ++epoch
            current?.cancel()
            current = null
            currentIsRematch = false
            lastServer = null
            pendingRematch.set(false)
        }
        // Visible to the UI right away; the file deletion follows.
        _library.value = null
        _status.value = ScanStatus.Idle
        return scope.launch {
            stateLock.withLock {
                try {
                    store.clear()
                    enricher.clearCache()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("deleting the store failed: ${e.javaClass.simpleName}")
                }
                if (epochNow() == myEpoch) {
                    _library.value = null
                    _status.value = ScanStatus.Idle
                }
            }
        }
    }

    // ---- refresh ----

    private suspend fun runRefresh(server: SmbServer, force: Boolean, myEpoch: Int) {
        val me = currentCoroutineContext()[Job]
        try {
            doRefresh(server, force, myEpoch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // An unexpected error must never stop the app: the saved library is shown.
            log("refresh failed: ${e.javaClass.simpleName}")
            publishStatus(myEpoch, ScanStatus.Offline(clock(), smbErrorMessage(e)))
        } finally {
            lastAttemptMs = clock()
            startQueuedRematch(myEpoch, me)
        }
    }

    // ---- rematch ----

    private suspend fun runRematch(myEpoch: Int) {
        val me = currentCoroutineContext()[Job]
        val before = _status.value
        try {
            doRematch(myEpoch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("rematch failed: ${e.javaClass.simpleName}")
            publishStatus(myEpoch, before)
        } finally {
            startQueuedRematch(myEpoch, me)
        }
    }

    private suspend fun doRematch(myEpoch: Int) {
        // Only the library in memory: it always belongs to the current folder (a stale one is never shown).
        val library = _library.value ?: return
        val t0 = System.nanoTime()
        var requestedItems = 0
        val result = enricher.enrich(
            library = library,
            force = false,
            onProgress = { done, total ->
                requestedItems = total
                publishStatus(myEpoch, ScanStatus.Matching(done, total))
            },
            onUpdate = { lib -> publishLibrary(myEpoch, lib) },
        )
        log("rematch: items=$requestedItems tmdb=${result.availability} time_ms=${ms(t0)}")
        if (!publishLibrary(myEpoch, result.library)) return
        stateLock.withLock { if (epochNow() == myEpoch) _tmdb.value = result.availability }
        publishStatus(myEpoch, ScanStatus.Done(clock(), 0, 0))
    }

    /**
     * Called when a refresh or rematch ends: starts the queued rematch, if any, in the same slot. The flag is
     * consumed only by the job that still owns the slot, in the current epoch: a job cancelled by [clear] must
     * not eat a newer request, and a rematch preempted by [refresh] must not start next to it.
     */
    private fun startQueuedRematch(myEpoch: Int, me: Job?) {
        synchronized(epochLock) {
            if (epoch == myEpoch && current === me && pendingRematch.getAndSet(false)) {
                currentIsRematch = true
                current = scope.launch { runRematch(myEpoch) }
            } else if (current === me) {
                current = null
                currentIsRematch = false
            }
        }
    }

    private suspend fun doRefresh(server: SmbServer, force: Boolean, myEpoch: Int) {
        val sourceId = sourceIdOf(server)
        publishStatus(myEpoch, ScanStatus.Scanning(0))

        var previous = _library.value ?: loadSaved()
        if (previous != null && previous.sourceId != sourceId) {
            // Another folder: the old library must no longer be shown (the merger starts from scratch).
            stateLock.withLock { if (epochNow() == myEpoch) _library.value = null }
            previous = null
        }
        // Cached text of the current language applies before the walk: it must not depend on the folder.
        previous?.let { old ->
            val local = enricher.localize(old)
            if (local != old) {
                if (!publishLibrary(myEpoch, local)) return
                previous = local
            }
        }

        // 1) SMB walk. If the root cannot be read, the saved library stays as it is.
        val t0 = System.nanoTime()
        val walk = try {
            withContext(ioDispatcher) {
                SmbWalker(listerFor(server)).walk(server.folder) { folders ->
                    publishStatus(myEpoch, ScanStatus.Scanning(folders))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("folder not readable (${e.javaClass.simpleName}) after ${ms(t0)} ms")
            publishStatus(myEpoch, ScanStatus.Offline(clock(), smbErrorMessage(e)))
            return
        }
        log("walk: entries=${walk.entries.size} unreadable=${walk.failedDirs.size} time_ms=${ms(t0)}")

        // 2) classification, merge, save
        val t1 = System.nanoTime()
        val recognized = withContext(defaultDispatcher) { FolderClassifier.classify(walk.entries, currentYear()) }
        log("classification: items=${recognized.size} time_ms=${ms(t1)}")
        val merged = LibraryMerger.merge(previous, sourceId, walk, recognized, clock())
        if (!publishLibrary(myEpoch, merged.library)) return
        log(
            "merge: movies=${merged.library.movies.size} shows=${merged.library.shows.size} " +
                "added=${merged.added} removed=${merged.removed}",
        )

        // 3) TMDb matching (saves and publishes every 5 items)
        val t2 = System.nanoTime()
        var requestedItems = 0
        val result = enricher.enrich(
            library = merged.library,
            force = force,
            onProgress = { done, total ->
                requestedItems = total
                publishStatus(myEpoch, ScanStatus.Matching(done, total))
            },
            onUpdate = { lib -> publishLibrary(myEpoch, lib) },
        )
        log("matching: items=$requestedItems tmdb=${result.availability} time_ms=${ms(t2)}")
        if (!publishLibrary(myEpoch, result.library)) return
        stateLock.withLock { if (epochNow() == myEpoch) _tmdb.value = result.availability }
        publishStatus(myEpoch, ScanStatus.Done(clock(), merged.added, merged.removed))
        log("done: movies=${result.library.movies.size} shows=${result.library.shows.size} total_time_ms=${ms(t0)}")

        val hook = afterFirstSuccess
        if (hook != null && firstSuccessDone.compareAndSet(false, true)) {
            scope.launch(ioDispatcher) {
                try {
                    hook(server)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("diagnostics failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    /** Saves and publishes, unless clear() ran in the meantime. false = discarded. */
    private suspend fun publishLibrary(myEpoch: Int, library: Library): Boolean = stateLock.withLock {
        if (epochNow() != myEpoch) return@withLock false
        try {
            store.save(library)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Disk full or similar: the library is shown anyway, and saving is retried next time.
            log("saving failed: ${e.javaClass.simpleName}")
        }
        _library.value = library
        true
    }

    private fun publishStatus(myEpoch: Int, status: ScanStatus) {
        if (epochNow() == myEpoch) _status.value = status
    }

    private suspend fun loadSaved(): Library? = try {
        store.load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun epochNow(): Int = synchronized(epochLock) { epoch }

    private fun ms(startNanos: Long) = (System.nanoTime() - startNanos) / 1_000_000

    // android.util.Log is not available in JVM tests: logging must never make anything fail.
    private fun log(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private companion object {
        const val TAG = "FilmLibrary"
        const val STALE_MS = 15L * 60 * 1000
        val DONE: Job = Job().apply { complete() }
    }
}
