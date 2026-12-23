package it.homecinema.tv.library

import android.util.Log
import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.WalkResult
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.parse.FolderClassifier
import it.homecinema.tv.library.scan.SmbWalker
import it.homecinema.tv.library.store.LibraryMerger
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.source.ACCESS_REDUCED
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.source.ScanAccess
import it.homecinema.tv.source.SourceUnavailable
import it.homecinema.tv.source.UNSTABLE_LISTING
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the library of the active source in memory and on disk and drives its refresh (docs/LIBRARY_PLAN.md
 * §1.4): folder walk, classification, merge, save, TMDb matching.
 * Each source has its own store and enricher. Every change of source moves to a new epoch, and a run only
 * publishes in the epoch it was started in and only saves to the store of its own source.
 * No log contains a URL, key, host, user name or password.
 */
class LibraryRepository(
    private val storeFor: suspend (sourceId: String) -> LibraryStore,
    private val accessFor: (LibrarySource) -> ScanAccess,
    private val enricherFor: suspend (sourceId: String) -> MetadataEnricher,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val currentYear: () -> Int,
    /** TMDb availability before the first matching (NO_KEY when there is no key). */
    initialTmdb: TmdbAvailability = TmdbAvailability.AVAILABLE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Called (on [ioDispatcher]) after the first successful refresh of the session; only for debug diagnostics. */
    private val afterFirstSuccess: ((LibrarySource) -> Unit)? = null,
) {
    private val _library = MutableStateFlow<Library?>(null)
    val library: StateFlow<Library?> = _library.asStateFlow()

    private val _status = MutableStateFlow<ScanStatus>(ScanStatus.Idle)
    val status: StateFlow<ScanStatus> = _status.asStateFlow()

    private val _tmdb = MutableStateFlow(initialTmdb)
    val tmdb: StateFlow<TmdbAvailability> = _tmdb.asStateFlow()

    /** Serializes disk reads, writes and deletions. */
    private val stateLock = Mutex()

    /** Guards the fields below, and makes "is this epoch still current" and the publication one step. */
    private val epochLock = Any()
    private var epoch = 0
    private var current: Job? = null
    /** True while [current] is a rematch (a refresh preempts it, see [refresh]). */
    private var currentIsRematch = false
    private var active: LibrarySource? = null
    /** A source has been activated in this process: the first one is always rescanned. */
    private var sourceActivated = false
    /** The last deletion asked for by [clear]; the next activation or refresh waits for it. */
    private var clearing: Job? = null

    /**
     * Held for the length of a folder walk, so a new one starts only after a cancelled one has stopped listing. The
     * network sources share a session, hence one lock; each local source has its own, so that a hung drive does not
     * block the others.
     */
    private val networkWalkLock = Mutex()
    private val localWalkLocks = ConcurrentHashMap<String, Mutex>()

    /** Sources whose last scan could not read the folder at all. */
    private val unreadSources: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The wait for [scanAgainLater]. Written under [epochLock]. */
    private var laterScan: Job? = null

    /** A rematch requested while a refresh or another rematch was running; run when that one ends. Written under [epochLock]. */
    private val pendingRematch = AtomicBoolean(false)

    /** When each source was last refreshed, successfully or not. */
    private val lastAttemptMs = ConcurrentHashMap<String, Long>()
    private val started = AtomicBoolean(false)

    /** True once a source, or none, has been activated in this process (it survives activity recreation). */
    val isStarted: Boolean get() = started.get()

    val activeSource: LibrarySource? get() = synchronized(epochLock) { active }
    private val firstSuccessDone = AtomicBoolean(false)

    /** The local sources walked, repeat included, since the start of the process. */
    private val walkedLocal: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Shows the library of [source] in place of the current one. It publishes `Scanning` right away (no flash of
     * "no movies"), reads that source's saved library and publishes it. The first source of the process is then
     * refreshed; later ones only if their last scan is older than 15 minutes or left folders unread, otherwise the
     * matching is completed without rescanning. The source already active does nothing, unless its credentials changed: then it is
     * refreshed. null = no source, so no library: a saved one may belong to a folder that is no longer configured.
     */
    fun activate(source: LibrarySource?): Job = synchronized(epochLock) {
        started.set(true)
        val previous = active
        if (source == null) {
            if (previous != null) switchLocked(null)
            return@synchronized DONE
        }
        if (previous != null && previous.id == source.id) {
            if (previous.sameAccess(source)) return@synchronized current ?: DONE
            switchLocked(source)
            return@synchronized launchRefresh(source, force = false)
        }
        val first = !sourceActivated
        switchLocked(source)
        val myEpoch = epoch
        val deletion = clearing
        scope.launch { runActivation(source, first, deletion, myEpoch) }.also { current = it }
    }

    /**
     * Refreshes [source], activating it if it is not the active one. While a refresh of the same source is
     * running the new one is ignored (it returns an already completed Job), unless [restart] is set: that one
     * cancels it and starts again. A running rematch is cancelled and replaced: the refresh re-matches all the
     * NO_KEY/PENDING/ERROR items anyway.
     * [force] also retries the NOT_FOUND and ERROR items.
     */
    fun refresh(
        source: LibrarySource,
        force: Boolean = false,
        restart: Boolean = false,
        /** The drive of a local source has just been connected: its index may still be incomplete. */
        mounted: Boolean = false,
    ): Job = synchronized(epochLock) {
        if (restart || active?.sameAccess(source) != true) {
            switchLocked(source)
            return@synchronized launchRefresh(source, force, mounted = mounted)
        }
        refreshLocked(source, force, mounted = mounted)
    }

    /** Called under [epochLock], for the active source: a running refresh wins, a running rematch gives way. */
    private fun refreshLocked(
        source: LibrarySource,
        force: Boolean,
        deferred: Boolean = false,
        mounted: Boolean = false,
    ): Job {
        val running = current
        if (running?.isActive == true) {
            if (!currentIsRematch) return DONE
            running.cancel()
            pendingRematch.set(false)
        }
        return launchRefresh(source, force, deferred, mounted)
    }

    /**
     * With limited access the list of videos is the system's index, which may not be ready just after a drive is
     * connected: files are only removed by a scan made [INDEX_DELAY_MS] later, and a first scan of the drive is
     * repeated then, to find what was missing.
     */
    private fun scanAgainLater(source: LibrarySource, myEpoch: Int) {
        ifCurrent(myEpoch) {
            laterScan?.cancel()
            laterScan = scope.launch {
                delay(INDEX_DELAY_MS)
                // A refresh still running (matching, for instance) would make this one be ignored.
                while (true) {
                    val running = synchronized(epochLock) {
                        current?.takeIf { epoch == myEpoch && it.isActive && !currentIsRematch }
                    } ?: break
                    running.join()
                }
                ifCurrent(myEpoch) { refreshLocked(source, force = false, deferred = true) }
            }
        }
    }

    /**
     * The user picked [source] as the library folder, in place of [previous]. A changed folder or login is always
     * scanned, however recent its saved library (which shows at once). The same one is scanned again only if
     * [busyOrOffline], read before the shared session was reset: a running scan has lost its connection.
     */
    fun choose(source: LibrarySource, previous: LibrarySource?, busyOrOffline: Boolean): Job =
        if (previous?.sameAccess(source) != true || busyOrOffline) refresh(source, restart = true) else activate(source)

    /**
     * Re-runs TMDb matching on the library already in memory, without scanning the folder again. Used after the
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
     * [maxAgeMs], or at once if a local source could not be read (the drive may have been connected, or the access
     * granted, in the meantime) or was read with limited access and now all files can be. Without an active source (first launch) it does nothing: [activate] takes care of that.
     */
    fun refreshIfStale(maxAgeMs: Long = STALE_MS): Job? = synchronized(epochLock) {
        // Checked and started in one step: the source cannot change in between.
        val source = active ?: return@synchronized null
        val scanned = _library.value?.takeIf { it.sourceId == source.id }?.lastScanMs ?: 0L
        // A local library that could not be read, or that was built seeing less than can be seen now.
        val retry = source is LocalSource && (
            _status.value is ScanStatus.Offline ||
                (_library.value?.scanAccess == StorageAccess.LIMITED.name &&
                    accessFor(source).accessLevel(source) == StorageAccess.FULL)
            )
        if (!retry && clock() - maxOf(scanned, lastAttemptMs[source.id] ?: 0L) < maxAgeMs) return@synchronized null
        refresh(source, mounted = source is LocalSource && _status.value is ScanStatus.Offline)
    }

    /**
     * "Remove folder": deletes the library and caches of [source] (the active one by default). If it is the active
     * one, it also stops the running refresh and empties the library and the status. Other sources are not touched.
     */
    fun clear(source: LibrarySource? = null): Job = synchronized(epochLock) {
        clearById(source?.id ?: active?.id)
    }

    /** As [clear], for a source known only by its id (one that cannot be opened any more, for instance). */
    fun clearById(targetId: String?): Job = synchronized(epochLock) {
        if (targetId != null && targetId == active?.id) switchLocked(null)
        val earlier = clearing
        scope.launch {
            earlier?.join()
            if (targetId == null) return@launch
            stateLock.withLock {
                try {
                    storeFor(targetId).clear()
                    enricherFor(targetId).clearCache()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("deleting the store failed: ${e.javaClass.simpleName}")
                }
            }
        }.also { clearing = it }
    }

    /**
     * The library of a source as last saved, whether or not it is the active one; null if it was never scanned or
     * cannot be read.
     */
    suspend fun savedLibrary(sourceId: String): Library? {
        _library.value?.takeIf { it.sourceId == sourceId }?.let { return it }
        return try {
            loadSaved(storeFor(sourceId))?.takeIf { it.sourceId == sourceId }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("reading the store failed: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Called under [epochLock]: ends the current epoch and makes [source] the active one. */
    private fun switchLocked(source: LibrarySource?) {
        epoch++
        current?.cancel()
        current = null
        currentIsRematch = false
        pendingRematch.set(false)
        if (source == null || _library.value?.sourceId != source.id) _library.value = null
        active = source
        if (source != null) {
            sourceActivated = true
            started.set(true)
        }
        _status.value = if (source == null) ScanStatus.Idle else ScanStatus.Scanning(0)
    }

    /** Called under [epochLock]. */
    private fun launchRefresh(
        source: LibrarySource,
        force: Boolean,
        deferred: Boolean = false,
        mounted: Boolean = false,
    ): Job {
        val myEpoch = epoch
        currentIsRematch = false
        val deletion = clearing
        return scope.launch { runRefresh(source, force, deletion, myEpoch, deferred, mounted) }.also { current = it }
    }

    // ---- activation ----

    private suspend fun runActivation(source: LibrarySource, first: Boolean, deletion: Job?, myEpoch: Int) {
        val me = currentCoroutineContext()[Job]
        var scannedWith: StorageAccess? = null
        try {
            deletion?.join()
            val store = storeFor(source.id)
            val saved = loadSaved(store)?.takeIf { it.sourceId == source.id }
                // In the profile's language even if the folder cannot be reached later.
                ?.let { enricherFor(source.id).localize(it) }
            if (saved != null) {
                ifCurrent(myEpoch) { if (_library.value == null) _library.value = saved }
                log("saved library: movies=${saved.movies.size} shows=${saved.shows.size}")
            }
            val lastScan = saved?.lastScanMs
            val unread = saved?.partialScan == true || source.id in unreadSources
            if (first || unread || lastScan == null || clock() - lastScan >= STALE_MS) {
                scannedWith = refreshAndStamp(source, force = false, myEpoch)
            } else {
                synchronized(epochLock) { if (current === me) currentIsRematch = true }
                doRematch(myEpoch, idleIfNothing = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("activation failed: ${e.javaClass.simpleName}")
            publishStatus(myEpoch, offline(accessFor(source), e))
        } finally {
            rescanIfAccessGrew(source, scannedWith, myEpoch, me)
            startQueuedRematch(myEpoch, me)
        }
    }

    // ---- refresh ----

    private suspend fun runRefresh(
        source: LibrarySource,
        force: Boolean,
        deletion: Job?,
        myEpoch: Int,
        deferred: Boolean,
        mounted: Boolean,
    ) {
        val me = currentCoroutineContext()[Job]
        var scannedWith: StorageAccess? = null
        try {
            deletion?.join()
            scannedWith = refreshAndStamp(source, force, myEpoch, deferred, mounted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // An unexpected error must never stop the app: the saved library is shown.
            log("refresh failed: ${e.javaClass.simpleName}")
            publishStatus(myEpoch, offline(accessFor(source), e))
        } finally {
            rescanIfAccessGrew(source, scannedWith, myEpoch, me)
            startQueuedRematch(myEpoch, me)
        }
    }

    /**
     * "All files" may be granted while a run is going on, when a new refresh is ignored: if the run [me] scanned with
     * limited access ([scannedWith]) and ends with full access, one more follows.
     */
    private fun rescanIfAccessGrew(source: LibrarySource, scannedWith: StorageAccess?, myEpoch: Int, me: Job?) {
        if (scannedWith != StorageAccess.LIMITED) return
        synchronized(epochLock) {
            if (epoch != myEpoch || current !== me || accessFor(source).accessLevel(source) != StorageAccess.FULL) return
            // The refresh matches everything pending too.
            pendingRematch.set(false)
            launchRefresh(source, force = false)
        }
    }

    private suspend fun refreshAndStamp(
        source: LibrarySource,
        force: Boolean,
        myEpoch: Int,
        deferred: Boolean = false,
        mounted: Boolean = false,
    ): StorageAccess? {
        try {
            return doRefresh(source, force, myEpoch, deferred, mounted)
        } finally {
            // A run that was superseded says nothing about when the source was last tried.
            ifCurrent(myEpoch) { lastAttemptMs[source.id] = clock() }
        }
    }

    // ---- rematch ----

    private suspend fun runRematch(myEpoch: Int) {
        val me = currentCoroutineContext()[Job]
        val before = _status.value.takeUnless { it is ScanStatus.Scanning || it is ScanStatus.Matching } ?: ScanStatus.Idle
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

    private suspend fun doRematch(myEpoch: Int, idleIfNothing: Boolean = false) {
        // The library in memory says which source's store and caches this run uses.
        var library: Library? = null
        if (!ifCurrent(myEpoch) { library = _library.value }) return
        val start = library ?: return
        val store = storeFor(start.sourceId)
        val t0 = System.nanoTime()
        var requestedItems = 0
        val result = enricherFor(start.sourceId).enrich(
            library = start,
            force = false,
            onProgress = { done, total ->
                requestedItems = total
                publishStatus(myEpoch, ScanStatus.Matching(done, total))
            },
            onUpdate = { lib -> publishLibrary(myEpoch, store, lib) },
        )
        log("rematch: items=$requestedItems tmdb=${result.availability} time_ms=${ms(t0)}")
        if (!publishLibrary(myEpoch, store, result.library)) return
        ifCurrent(myEpoch) { _tmdb.value = result.availability }
        publishStatus(
            myEpoch,
            if (idleIfNothing && requestedItems == 0) ScanStatus.Idle else ScanStatus.Done(clock(), 0, 0),
        )
    }

    /**
     * Called when a job ends: starts the queued rematch, if any, in the same slot. The flag is consumed only by
     * the job that still owns the slot, in the current epoch: a job cancelled by a change of source must not eat
     * a newer request, and a rematch preempted by [refresh] must not start next to it.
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

    /** The access the folder was walked with; null if it was not, or the source has no levels. */
    private suspend fun doRefresh(
        source: LibrarySource,
        force: Boolean,
        myEpoch: Int,
        deferred: Boolean,
        mounted: Boolean,
    ): StorageAccess? {
        val sourceId = source.id
        publishStatus(myEpoch, ScanStatus.Scanning(0))
        val store = storeFor(sourceId)
        val enricher = enricherFor(sourceId)

        var previous = (_library.value?.takeIf { it.sourceId == sourceId } ?: loadSaved(store))
            ?.takeIf { it.sourceId == sourceId }
        // Cached text of the current language applies before the walk: it must not depend on the folder.
        previous?.let { old ->
            val local = enricher.localize(old)
            if (local != old) {
                if (!publishLibrary(myEpoch, store, local)) return null
                previous = local
            }
        }
        // Shown even if the folder turns out to be unreachable.
        previous?.let { old -> ifCurrent(myEpoch) { if (_library.value == null) _library.value = old } }

        // 1) folder walk. If the root cannot be read, the saved library stays as it is.
        val t0 = System.nanoTime()
        val access = accessFor(source)
        suspend fun scan(): Scan {
            val (walk, level) = walk(source, access, previous, myEpoch)
            log("walk: entries=${walk.entries.size} unreadable=${walk.failedDirs.size} time_ms=${ms(t0)}")

            // 2) classification, merge
            val t1 = System.nanoTime()
            val recognized = withContext(defaultDispatcher) { FolderClassifier.classify(walk.entries, currentYear()) }
            log("classification: items=${recognized.size} time_ms=${ms(t1)}")
            val merged = LibraryMerger.merge(previous, sourceId, walk, recognized, clock())
            return Scan(level, merged.copy(library = merged.library.copy(scanAccess = level?.name)))
        }

        val merged = try {
            var scanned = scan()
            // A failing drive can list less than it holds without any error: a local library only loses files if
            // a second look, a moment later, says the same.
            if (source is LocalSource && missingFiles(previous, scanned.merged.library).isNotEmpty()) {
                // Not for the later scan itself, nor when the user asks for a refresh.
                if (scanned.level == StorageAccess.LIMITED && !deferred && !force) {
                    publishStatus(myEpoch, ScanStatus.Done(clock(), 0, 0))
                    scanAgainLater(source, myEpoch)
                    return scanned.level
                }
                delay(CONFIRM_DELAY_MS)
                val again = scan()
                val missing = missingFiles(previous, again.merged.library)
                if (missing.isNotEmpty() && missing != missingFiles(previous, scanned.merged.library)) {
                    throw SourceUnavailable(UNSTABLE_LISTING)
                }
                scanned = again
            }
            scanned.merged
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("folder not readable (${e.javaClass.simpleName}) after ${ms(t0)} ms")
            ifCurrent(myEpoch) {
                unreadSources += source.id
                _status.value = offline(access, e)
            }
            return null
        }
        ifCurrent(myEpoch) { unreadSources -= source.id }

        val level = merged.library.scanAccess?.let(StorageAccess::valueOf)
        if (!publishLibrary(myEpoch, store, merged.library)) return level
        // The index of a drive just connected (maybe while the app was closed), or never scanned, may have listed
        // only part of it. A source counts as walked once it needs no repeat, so one dropped by a switch is not lost.
        if (source is LocalSource) {
            val partial = mounted || previous == null || sourceId !in walkedLocal
            if (level == StorageAccess.LIMITED && !deferred && partial) {
                scanAgainLater(source, myEpoch)
            } else {
                walkedLocal.add(sourceId)
            }
        }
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
            onUpdate = { lib -> publishLibrary(myEpoch, store, lib) },
        )
        log("matching: items=$requestedItems tmdb=${result.availability} time_ms=${ms(t2)}")
        if (!publishLibrary(myEpoch, store, result.library)) return level
        ifCurrent(myEpoch) { _tmdb.value = result.availability }
        publishStatus(myEpoch, ScanStatus.Done(clock(), merged.added, merged.removed))
        log("done: movies=${result.library.movies.size} shows=${result.library.shows.size} total_time_ms=${ms(t0)}")

        val hook = afterFirstSuccess
        if (hook != null && firstSuccessDone.compareAndSet(false, true)) {
            scope.launch(ioDispatcher) {
                try {
                    hook(source)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("diagnostics failed: ${e.javaClass.simpleName}")
                }
            }
        }
        return level
    }

    /** One blocking walk of [source], with the checks that make it believable. */
    private suspend fun walk(
        source: LibrarySource,
        access: ScanAccess,
        previous: Library?,
        myEpoch: Int,
    ): Pair<WalkResult, StorageAccess?> {
        val lock = if (source is LocalSource) localWalkLocks.getOrPut(source.id) { Mutex() } else networkWalkLock
        return lock.withLock {
            withContext(ioDispatcher) {
                ensureActive()
                access.ensureAvailable(source)
                val level = access.accessLevel(source)
                if (previous?.scanAccess == StorageAccess.FULL.name && level == StorageAccess.LIMITED) {
                    throw SourceUnavailable(ACCESS_REDUCED)
                }
                val lister = access.lister(source)
                // The walk blocks and does not see cancellation by itself: checked before every listing.
                val whileActive = object : RemoteLister {
                    override fun list(path: String): List<RemoteEntry> {
                        ensureActive()
                        return lister.list(path)
                    }
                }
                val walked = SmbWalker(whileActive).walk(source.rootPath) { folders ->
                    publishStatus(myEpoch, ScanStatus.Scanning(folders))
                }
                // A drive or a permission lost on the way leaves folders out without any error.
                access.ensureAvailable(source)
                if (level == StorageAccess.FULL && access.accessLevel(source) != level) {
                    throw SourceUnavailable(ACCESS_REDUCED)
                }
                walked to level
            }
        }
    }

    private class Scan(val level: StorageAccess?, val merged: LibraryMerger.Result)

    private fun Library.filePaths(): Set<String> =
        movies.flatMapTo(HashSet()) { movie -> movie.files.map { it.path } } +
            shows.flatMap { show -> show.episodes.map { it.file.path } }

    /** The files of [previous] that [next] no longer has. */
    private fun missingFiles(previous: Library?, next: Library): Set<String> =
        previous?.filePaths().orEmpty() - next.filePaths()

    /** Saves to [store] and publishes, unless the source changed in the meantime. false = discarded. */
    private suspend fun publishLibrary(myEpoch: Int, store: LibraryStore, library: Library): Boolean = stateLock.withLock {
        if (!ifCurrent(myEpoch) {}) return@withLock false
        try {
            store.save(library)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Disk full or similar: the library is shown anyway, and saving is retried next time.
            log("saving failed: ${e.javaClass.simpleName}")
        }
        // Checked again: the source may have changed while saving.
        ifCurrent(myEpoch) { _library.value = library }
    }

    private fun publishStatus(myEpoch: Int, status: ScanStatus) {
        ifCurrent(myEpoch) { _status.value = status }
    }

    /** Runs [block] only if [myEpoch] is still the current one, with no change of source in between. */
    private inline fun ifCurrent(myEpoch: Int, block: () -> Unit): Boolean = synchronized(epochLock) {
        if (epoch != myEpoch) return@synchronized false
        block()
        true
    }

    private fun offline(access: ScanAccess, error: Throwable): ScanStatus.Offline {
        val problem = access.problem(error)
        return ScanStatus.Offline(clock(), problem.message, problem.kind)
    }

    private suspend fun loadSaved(store: LibraryStore): Library? = try {
        stateLock.withLock { store.load() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("reading the store failed: ${e.javaClass.simpleName}")
        null
    }

    private fun ms(startNanos: Long) = (System.nanoTime() - startNanos) / 1_000_000

    // android.util.Log is not available in JVM tests: logging must never make anything fail.
    private fun log(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private companion object {
        const val TAG = "FilmLibrary"
        const val STALE_MS = 15L * 60 * 1000
        /** Before a second listing confirms that files are gone. */
        const val CONFIRM_DELAY_MS = 1_500L
        /** Time given to the system's media index after a drive is mounted. */
        const val INDEX_DELAY_MS = 30_000L
        val DONE: Job = Job().apply { complete() }
    }
}
