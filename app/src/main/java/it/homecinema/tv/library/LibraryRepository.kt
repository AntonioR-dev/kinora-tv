package it.homecinema.tv.library

import android.util.Log
import it.homecinema.tv.data.jellyfin.JellyfinException
import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.data.plex.PlexException
import it.homecinema.tv.library.model.FixType
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MAX_PATHS
import it.homecinema.tv.library.model.PendingReset
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.model.TitleFix
import it.homecinema.tv.library.model.TitleFixes
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.model.capPaths
import it.homecinema.tv.library.model.paths
import it.homecinema.tv.library.store.FixStore
import it.homecinema.tv.library.store.LibraryMerger
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.store.MemoryFixStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.source.FileTreeSource
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.source.ScanAccess
import it.homecinema.tv.source.ServerSource
import it.homecinema.tv.source.ServerType
import it.homecinema.tv.source.SourceUnavailable
import it.homecinema.tv.source.UNSTABLE_LISTING
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the library of the active source in memory and on disk and drives its refresh (docs/LIBRARY_PLAN.md
 * §1.4): reading (see [LibraryReader]), merge, save, TMDb matching.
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
    currentYear: () -> Int,
    /** TMDb availability before the first matching (NO_KEY when there is no key). */
    initialTmdb: TmdbAvailability = TmdbAvailability.AVAILABLE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Called (on [ioDispatcher]) after the first successful refresh of the session; only for debug diagnostics. */
    private val afterFirstSuccess: ((LibrarySource) -> Unit)? = null,
    /** Reads the sources on servers, one reader for each type. By default there is no server to read from. */
    private val serverReaders: Map<ServerType, LibraryReader> = mapOf(
        ServerType.PLEX to PlexLibraryReader(
            { _, _, _, _ -> throw PlexException(PlexException.Kind.NO_SERVER) }, defaultDispatcher,
        ),
        ServerType.JELLYFIN to JellyfinLibraryReader(
            { _, _, _ -> throw JellyfinException(JellyfinException.Kind.NETWORK) }, defaultDispatcher,
        ),
    ),
    /** The fixes of each source; by default they are only kept in memory. */
    private val fixesFor: suspend (sourceId: String) -> FixStore = memoryFixes(),
) {
    private val _library = MutableStateFlow<Library?>(null)
    val library: StateFlow<Library?> = _library.asStateFlow()

    private val _status = MutableStateFlow<ScanStatus>(ScanStatus.Idle)
    val status: StateFlow<ScanStatus> = _status.asStateFlow()

    private val _tmdb = MutableStateFlow(initialTmdb)
    val tmdb: StateFlow<TmdbAvailability> = _tmdb.asStateFlow()

    /** Serializes disk reads, writes and deletions. */
    private val stateLock = Mutex()

    /**
     * Changes to single titles, applied again to what a run started before them publishes. Read and written under
     * [stateLock].
     */
    private var changeSeq = 0L
    private val changes = ArrayList<Change>()

    private class Change(val seq: Long, val generation: Int, val patch: TitlePatch)

    private val _titleRefresh = MutableStateFlow<Map<TitleId, TitleRefresh>>(emptyMap())
    /** The title refreshes of the active source: running, or finished and not dismissed. */
    val titleRefresh: StateFlow<Map<TitleId, TitleRefresh>> = _titleRefresh.asStateFlow()

    /** Guarded by [epochLock]. */
    private val refreshing = HashMap<TitleId, Deferred<TitleResult>>()
    /** The last fix or reset asked for: each one waits for the one before. Guarded by [epochLock]. */
    private var lastEdit: Job? = null
    /** Moves only when the source changes, unlike [epoch]. Written under [epochLock]. */
    @Volatile private var sourceGeneration = 0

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

    /** Lives as long as the repository: it holds the walk locks. */
    private val fileTreeReader = FileTreeReader(accessFor, currentYear, ioDispatcher, defaultDispatcher)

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
     * What [source] reads has changed (its chosen libraries). Its saved library is first marked as partial, so it is
     * scanned however recent it is, even if the process ends before that is done. It is scanned at once if [inUse]
     * or active, else the next time it is activated.
     */
    fun contentsChanged(source: LibrarySource, inUse: Boolean): Job = synchronized(epochLock) {
        unreadSources += source.id
        val earlier = clearing
        // Queued like a deletion: a run started from now on waits for it, and a change of source does not cancel it.
        val mark = scope.launch {
            earlier?.join()
            try {
                stateLock.withLock {
                    val store = storeFor(source.id)
                    val saved = store.load()?.takeIf { it.sourceId == source.id } ?: return@withLock
                    store.save(saved.copy(partialScan = true))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("marking the store failed: ${e.javaClass.simpleName}")
            }
        }
        clearing = mark
        if (!inUse && active?.id != source.id) return@synchronized mark
        val scan = refresh(source, restart = true)
        // The library in memory is what a failed or interrupted run would save again: it carries the mark too.
        _library.value?.takeIf { it.sourceId == source.id }?.let { _library.value = it.copy(partialScan = true) }
        scan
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

    /**
     * Downloads the metadata of one title again (an unmatched one is searched again), without reading files or
     * the server. It runs beside a running scan, which does not overwrite its result, and it goes on when the
     * caller is cancelled. A second request for a title already being refreshed returns the first one.
     */
    fun refreshTitle(type: TitleType, key: String): Deferred<TitleResult> = synchronized(epochLock) {
        val id = TitleId(type, key)
        refreshing[id]?.let { return@synchronized it }
        val generation = sourceGeneration
        _titleRefresh.value = _titleRefresh.value + (id to TitleRefresh.Running)
        // Lazy, so that it is registered before it can end.
        val job = scope.async(start = CoroutineStart.LAZY) {
            val me = currentCoroutineContext()[Job]
            val result = try {
                refreshOne(generation, type, key, me)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("title refresh failed: ${e.javaClass.simpleName}")
                TitleResult.Unreachable
            }
            synchronized(epochLock) { finishRefresh(generation, id, result, me) }
            result
        }
        refreshing[id] = job
        job.start()
        job
    }

    /** Forgets the outcome of a finished refresh. */
    fun dismissRefresh(type: TitleType, key: String): Unit = synchronized(epochLock) {
        val id = TitleId(type, key)
        if (_titleRefresh.value[id] is TitleRefresh.Finished) _titleRefresh.value = _titleRefresh.value - id
    }

    /** Called under [epochLock] by the job [me], as its last step; does nothing if it has already done it. */
    private fun finishRefresh(generation: Int, id: TitleId, result: TitleResult, me: Job?) {
        if (generation != sourceGeneration || refreshing[id] !== me) return
        refreshing.remove(id)
        val finished = TitleRefresh.Finished(result)
        var next = _titleRefresh.value + (id to finished)
        // Merged into another title: that one's page shows the outcome too.
        if (result is TitleResult.Done) next = next + (id.copy(key = result.key) to finished)
        _titleRefresh.value = next
    }

    private suspend fun refreshOne(generation: Int, type: TitleType, key: String, me: Job?): TitleResult {
        var start: Library? = null
        var startFix: TitleFix? = null
        stateLock.withLock {
            val library = synchronized(epochLock) { if (generation == sourceGeneration) _library.value else null }
                ?: return@withLock
            start = library
            startFix = fixOf(loadFixes(library.sourceId), library, type, key)
        }
        val before = start ?: return TitleResult.Gone
        val enricher = enricherFor(before.sourceId)
        val fetched = when (val answer = enricher.fetchTitle(before, type, key, startFix)) {
            is MetadataEnricher.Fetched.Failed -> return answer.result
            is MetadataEnricher.Fetched.Ready -> answer
        }
        // The language was changed meanwhile: the rematch that follows downloads in the new one.
        if (enricher.language() != fetched.language) return TitleResult.Gone
        return stateLock.withLock {
            val library = synchronized(epochLock) { if (generation == sourceGeneration) _library.value else null }
                ?: return@withLock TitleResult.Gone
            if (!isPresent(library, type, key)) return@withLock TitleResult.Gone
            // Fixed, reset or matched to something else meanwhile: what was downloaded is about the old choice.
            if (fixOf(loadFixes(library.sourceId), library, type, key)?.tmdbId != startFix?.tmdbId ||
                idOf(library, type, key) != idOf(before, type, key)
            ) {
                return@withLock TitleResult.Done(key)
            }
            commitLocked(generation, enricher, library, type, fetched.patch) { done ->
                finishRefresh(generation, TitleId(type, key), done, me)
            }
        }
    }

    // ---- fix and reset ----

    /**
     * Gives the title [key] the metadata of the TMDb id chosen by the user, which from now on wins over automatic
     * matching. If it cannot be downloaded or saved, nothing changes. It goes on when the caller is cancelled.
     */
    fun fixTitle(type: TitleType, key: String, tmdbId: Int): Deferred<TitleResult> =
        edit { generation -> fixOne(generation, type, key, tmdbId) }

    /**
     * Forgets the fix of the title [key] and matches it automatically again. If TMDb cannot be asked, nothing
     * changes; if it has no such title, the title is left unmatched.
     */
    fun resetTitle(type: TitleType, key: String): Deferred<TitleResult> =
        edit { generation -> resetOne(generation, type, key) }

    /** Runs [block] after the fixes and resets asked before it, in the repository's scope. */
    private fun edit(block: suspend (generation: Int) -> TitleResult): Deferred<TitleResult> = synchronized(epochLock) {
        val previous = lastEdit
        val generation = sourceGeneration
        val job = scope.async(start = CoroutineStart.LAZY) {
            previous?.join()
            try {
                block(generation)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("title change failed: ${e.javaClass.simpleName}")
                TitleResult.Unreachable
            }
        }
        lastEdit = job
        job.start()
        job
    }

    private suspend fun fixOne(generation: Int, type: TitleType, key: String, tmdbId: Int): TitleResult {
        // Again if the language changes while downloading: the choice must not be lost.
        repeat(EDIT_ATTEMPTS) {
            val start = synchronized(epochLock) { if (generation == sourceGeneration) _library.value else null }
                ?: return TitleResult.Gone
            val asked = keyOf(start, type, key) ?: return TitleResult.Gone
            val enricher = enricherFor(start.sourceId)
            val choice = TitleFix(fixType(type), listOf(asked), emptyList(), tmdbId, clock())
            val fetched = when (val answer = enricher.fetchTitle(start, type, asked, choice)) {
                is MetadataEnricher.Fetched.Failed -> return answer.result
                is MetadataEnricher.Fetched.Ready -> answer
            }
            if (enricher.language() != fetched.language) return@repeat
            return stateLock.withLock {
                val library = synchronized(epochLock) { if (generation == sourceGeneration) _library.value else null }
                    ?: return@withLock TitleResult.Gone
                val current = keyOf(library, type, asked) ?: return@withLock TitleResult.Gone
                // On a page that holds a title fixed by hand and one that is not, the choice is about the fixed one.
                val parts = partsOf(library, type, current)
                val known = loadFixes(library.sourceId)
                // By key first: files tie a title to a fix only when no key does (a renamed one).
                val fixed = parts.filter { known.find(fixType(type), it.key, emptyList()) != null }
                    .ifEmpty { parts.filter { known.find(fixType(type), it.key, it.paths) != null } }
                val others0 = parts - fixed.toSet()
                val mixed = fixed.isNotEmpty() && others0.isNotEmpty()
                val leaving = when {
                    !mixed -> emptyList()
                    fixed.any { it.key == current } -> others0
                    else -> fixed
                }
                val detach = leaving.mapTo(HashSet()) { it.key }
                val split = library.detaching(type, detach)
                val target = if (mixed && fixed.none { it.key == current }) fixed.first().key else current
                if (!isPresent(split, type, target)) return@withLock TitleResult.Gone
                // On a mixed page, only the files the earlier fixes recorded: a title with more files than the merge
                // kept leaves some on the other item until the source is read again, and they are not this one's.
                val paths = if (mixed) {
                    fixed.mapNotNull { known.find(fixType(type), it.key, it.paths) }.flatMap { it.paths }.distinct()
                } else {
                    pathsOf(split, type, target)
                }
                val keys = if (mixed) listOf(target) + fixed.map { it.key }.filter { it != target } else {
                    keysOf(library, type, current)
                }
                val store = fixesFor(library.sourceId)
                // Saved and registered under one lock: a run sees the fix, or applies the change.
                val fixes = write(store) { it.with(choice.copy(keys = keys, paths = capPaths(paths))) }
                    ?: return@withLock TitleResult.NotSaved
                val fix = fixes.find(choice.type, target, emptyList()) ?: return@withLock TitleResult.Gone
                // A key that stays behind is not the title's, even if an older fix listed it.
                val behind = if (mixed) others0.mapTo(HashSet()) { it.key } else emptySet()
                val others = fix.keys.toSet() - target - behind
                // Always a match state: the merged titles must be matched too, or they would not be joined.
                val matched = MatchState(MatchStatus.MATCHED, 1, clock())
                val patch = when (val p = fetched.patch) {
                    is TitlePatch.Movie -> p.copy(
                        key = target, match = p.match ?: matched, others = others, paths = paths.toSet(), detach = detach,
                    )
                    is TitlePatch.Show -> p.copy(
                        key = target, match = p.match ?: matched, others = others, paths = paths.toSet(), detach = detach,
                    )
                    is TitlePatch.Reset -> p
                }
                val cut = leaving.any { it.isCut }
                val done = commitLocked(generation, enricher, library, type, patch, cut) { done ->
                    forgetOutcome(type, key, done)
                }
                if (done is TitleResult.Done && cut) scanAfterSplit(generation)
                done
            }
        }
        return TitleResult.Gone
    }

    private suspend fun resetOne(generation: Int, type: TitleType, key: String): TitleResult {
        repeat(EDIT_ATTEMPTS) {
            val start = synchronized(epochLock) { if (generation == sourceGeneration) _library.value else null }
                ?: return TitleResult.Gone
            val asked = keyOf(start, type, key) ?: return TitleResult.Gone
            val enricher = enricherFor(start.sourceId)
            val language = enricher.language()
            val found = when (val answer = enricher.fetchAutomatic(start, type, asked)) {
                is MetadataEnricher.Fetched.Failed ->
                    if (answer.result == TitleResult.NotFound) null else return answer.result
                is MetadataEnricher.Fetched.Ready -> answer.patch
            }
            if (enricher.language() != language) return@repeat
            var others = emptySet<String>()
            var cut = false
            val result = stateLock.withLock {
                val library = synchronized(epochLock) { if (generation == sourceGeneration) _library.value else null }
                    ?: return@withLock TitleResult.Gone
                val current = keyOf(library, type, asked) ?: return@withLock TitleResult.Gone
                val keys = keysOf(library, type, current)
                val paths = pathsOf(library, type, current).toSet()
                val searchKey = enricher.searchKeyFor(library, type, current) ?: return@withLock TitleResult.Gone
                val store = fixesFor(library.sourceId)
                var removed = emptyList<TitleFix>()
                var dropped = emptyMap<String, Set<Int>>()
                write(store) { fixes ->
                    removed = fixes.matching(fixType(type), keys.toSet(), paths)
                    if (removed.isEmpty()) return@write fixes
                    // Only the keys of the removed fixes: another title merged into the page keeps its id.
                    dropped = removed.flatMap { fix -> fix.keys.map { it to fix.tmdbId } }
                        .groupBy({ it.first }, { it.second })
                        .mapValues { it.value.toSet() }
                    // Kept until the library is saved (see [settleResets]).
                    val pending = PendingReset(
                        fixType(type),
                        (keys + removed.flatMap { it.keys }).distinct(),
                        capPaths(paths.toList()),
                        dropped,
                        searchKey,
                    )
                    fixes.without(removed).let { it.copy(resets = it.resets + pending) }
                } ?: return@withLock TitleResult.NotSaved
                others = (keys + removed.flatMap { it.keys }).toSet() - current
                // The titles merged into this page are listed on their own again.
                val merged = partsOf(library, type, current).filter { it.key != current }
                cut = merged.any { it.isCut }
                val patch = TitlePatch.Reset(
                    type, current, others, paths, searchKey,
                    MatchState(MatchStatus.NOT_FOUND, 1, clock()), found, dropped,
                    merged.mapTo(HashSet()) { it.key },
                )
                commitLocked(generation, enricher, library, type, patch, cut) { done -> forgetOutcome(type, key, done) }
            }
            // A running scan may hold one of the merged titles apart: it is matched once that run ends.
            if (result is TitleResult.Done && cut) {
                scanAfterSplit(generation)
            } else if (result is TitleResult.Done && others.isNotEmpty()) {
                synchronized(epochLock) { if (generation == sourceGeneration) rematch() }
            }
            return result
        }
        return TitleResult.Gone
    }

    /** True if the title [key] has a match chosen by the user, which [resetTitle] would forget. */
    suspend fun hasFix(type: TitleType, key: String): Boolean = stateLock.withLock {
        val library = _library.value ?: return@withLock false
        val current = keyOf(library, type, key) ?: return@withLock false
        loadFixes(library.sourceId)
            .matching(fixType(type), keysOf(library, type, current).toSet(), pathsOf(library, type, current).toSet())
            .isNotEmpty()
    }

    /** A key of a page with its files: the title's own, or one merged into it. */
    private class Part(val key: String, val paths: List<String>, val isCut: Boolean)

    private fun partsOf(library: Library, type: TitleType, key: String): List<Part> {
        val absorbed = when (type) {
            TitleType.MOVIE -> library.movies.firstOrNull { it.key == key }?.absorbed
            TitleType.SHOW -> library.shows.firstOrNull { it.key == key }?.absorbed
        }.orEmpty()
        // Each file in one part only: a title merged with others also lists theirs.
        val owners = fileOwners(absorbed)
        val own = Part(key, pathsOf(library, type, key).filter { it !in owners }, false)
        // A list of paths at the cap may not be all of them (see capPaths).
        return listOf(own) + absorbed.map { title ->
            Part(title.key, title.paths.filter { owners[it] == title.key }, title.paths.size >= MAX_PATHS)
        }
    }

    /** Some files of a detached title are not known here: only reading the source again lists them right. */
    private fun scanAfterSplit(generation: Int): Unit = synchronized(epochLock) {
        val source = active
        if (generation == sourceGeneration && source != null) refresh(source, restart = true)
    }

    /**
     * Writes the fixes changed by [change], or nothing if it changes nothing. Null if they cannot be read or
     * written. Called under [stateLock].
     */
    private suspend fun write(store: FixStore, change: (TitleFixes) -> TitleFixes): TitleFixes? = try {
        val old = store.load()
        val next = change(old)
        if (next != old) store.save(next)
        next
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("saving the fixes failed: ${e.javaClass.simpleName}")
        null
    }

    /** A library with every change up to now is on disk: no reset is waiting any more. Under [stateLock]. */
    private suspend fun settleResets(sourceId: String) {
        write(fixesFor(sourceId)) { if (it.resets.isEmpty()) it else it.copy(resets = emptyList()) }
    }

    /**
     * Applies [patch] to [library], the one in memory, registers it for the runs in progress, saves and publishes.
     * Called under [stateLock]; [beforePublish] runs under [epochLock] too. [incomplete]: the source must be read
     * again, at the next start if it cannot be now.
     */
    private suspend fun commitLocked(
        generation: Int,
        enricher: MetadataEnricher,
        library: Library,
        type: TitleType,
        patch: TitlePatch,
        incomplete: Boolean = false,
        beforePublish: (TitleResult.Done) -> Unit,
    ): TitleResult {
        val patched = patch.applyTo(library)?.withoutRegainedIds() ?: return TitleResult.Gone
        val movies = DuplicateMerger.movies(patched.movies)
        val shows = DuplicateMerger.shows(patched.shows)
        val next = patched.copy(
            movies = movies.items, shows = shows.items, partialScan = patched.partialScan || incomplete,
        )
        changes.removeAll { it.generation != generation }
        changes += Change(++changeSeq, generation, patch)
        if (save(storeFor(next.sourceId), next)) settleResets(next.sourceId)
        val done = TitleResult.Done((movies.survivors + shows.survivors)[patch.key] ?: patch.key)
        // Under the lock: a removal of the source, which waits for it, deletes what is written here.
        if (generation != sourceGeneration) return TitleResult.Gone
        patch.tmdbId?.let { enricher.replaceCached(next, type, it) }
        synchronized(epochLock) {
            if (generation != sourceGeneration) return TitleResult.Gone
            // Before the library: the page of an absorbed title must know where it went as soon as it is gone.
            beforePublish(done)
            // The source may have been marked for a new scan meanwhile ([contentsChanged]).
            val partial = next.partialScan || _library.value?.partialScan == true
            _library.value = next.copy(partialScan = partial)
        }
        return done
    }

    /** Called under [epochLock]: the outcome of an earlier refresh says nothing about the title as it is now. */
    private fun forgetOutcome(type: TitleType, key: String, done: TitleResult.Done) {
        for (id in listOf(TitleId(type, key), TitleId(type, done.key))) {
            if (_titleRefresh.value[id] is TitleRefresh.Finished) _titleRefresh.value = _titleRefresh.value - id
        }
    }

    private fun fixType(type: TitleType) = if (type == TitleType.MOVIE) FixType.MOVIE else FixType.SHOW

    private fun isPresent(library: Library, type: TitleType, key: String): Boolean = when (type) {
        TitleType.MOVIE -> library.movies.any { it.key == key }
        TitleType.SHOW -> library.shows.any { it.key == key }
    }

    /** [key], or the key of the title it has been merged into; null if it is not there. */
    private fun keyOf(library: Library, type: TitleType, key: String): String? = when {
        isPresent(library, type, key) -> key
        type == TitleType.MOVIE -> library.movies.firstOrNull { m -> m.absorbed.any { it.key == key } }?.key
        else -> library.shows.firstOrNull { s -> s.absorbed.any { it.key == key } }?.key
    }

    /** The key of the title and those merged into it. */
    private fun keysOf(library: Library, type: TitleType, key: String): List<String> {
        val absorbed = when (type) {
            TitleType.MOVIE -> library.movies.firstOrNull { it.key == key }?.absorbed
            TitleType.SHOW -> library.shows.firstOrNull { it.key == key }?.absorbed
        }
        return listOf(key) + absorbed.orEmpty().map { it.key }
    }

    private fun pathsOf(library: Library, type: TitleType, key: String): List<String> = when (type) {
        TitleType.MOVIE -> library.movies.firstOrNull { it.key == key }?.paths
        TitleType.SHOW -> library.shows.firstOrNull { it.key == key }?.paths
    }.orEmpty()

    private fun idOf(library: Library, type: TitleType, key: String): Int? = when (type) {
        TitleType.MOVIE -> library.movies.firstOrNull { it.key == key }?.meta?.tmdbId
        TitleType.SHOW -> library.shows.firstOrNull { it.key == key }?.meta?.tmdbId
    }

    private fun fixOf(fixes: TitleFixes, library: Library, type: TitleType, key: String): TitleFix? =
        fixes.find(fixType(type), key, pathsOf(library, type, key))

    /** For a run or a refresh: fixes that cannot be read do not stop it. */
    private suspend fun loadFixes(sourceId: String): TitleFixes = try {
        fixesFor(sourceId).load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("reading the fixes failed: ${e.javaClass.simpleName}")
        TitleFixes()
    }

    /** Saves in the fixes the new keys of the titles that [library] ties to them by their files; returns them. */
    private suspend fun adoptKeys(myEpoch: Int, library: Library): TitleFixes = stateLock.withLock {
        val fixes = loadFixes(library.sourceId)
        val next = fixes.adopting(library)
        if (next !== fixes && ifCurrent(myEpoch) {}) {
            try {
                fixesFor(library.sourceId).save(next)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The files still tie them to the fix.
                log("saving the fixes failed: ${e.javaClass.simpleName}")
            }
        }
        next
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
                    fixesFor(targetId).clear()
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
        if (source?.id != active?.id) {
            sourceGeneration++
            refreshing.clear()
            _titleRefresh.value = emptyMap()
        }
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
            publishStatus(myEpoch, offline(source, e))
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
            publishStatus(myEpoch, offline(source, e))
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
        var since = 0L
        var fixes = TitleFixes()
        val current = stateLock.withLock {
            since = changeSeq
            ifCurrent(myEpoch) { library = _library.value }
                .also { if (it) library?.let { lib -> fixes = loadFixes(lib.sourceId) } }
        }
        if (!current) return
        val start = library ?: return
        val store = storeFor(start.sourceId)
        val t0 = System.nanoTime()
        var requestedItems = 0
        val enricher = enricherFor(start.sourceId)
        val result = enricher.enrich(
            library = start,
            force = false,
            onProgress = { done, total ->
                requestedItems = total
                publishStatus(myEpoch, ScanStatus.Matching(done, total))
            },
            onUpdate = { lib -> publishLibrary(myEpoch, store, lib, since) },
            fixes = fixes,
        )
        log("rematch: items=$requestedItems tmdb=${result.availability} time_ms=${ms(t0)}")
        if (!publishResult(myEpoch, store, enricher, result, since)) return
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

        // The library this run starts from and the changes it already holds, taken in one step.
        var since = 0L
        var previous = stateLock.withLock {
            since = changeSeq
            (_library.value?.takeIf { it.sourceId == sourceId } ?: loadLocked(store))?.takeIf { it.sourceId == sourceId }
        }
        // Cached text of the current language applies before the walk: it must not depend on the folder.
        previous?.let { old ->
            val local = enricher.localize(old)
            if (local != old) {
                if (publishLibrary(myEpoch, store, local, since) == null) return null
                previous = local
            }
        }
        // Shown even if the folder turns out to be unreachable.
        previous?.let { old -> ifCurrent(myEpoch) { if (_library.value == null) _library.value = old } }

        // 1) reading of the source. If the root cannot be read, the saved library stays as it is.
        val t0 = System.nanoTime()
        val reader = readerFor(source)
        suspend fun scan(): Scan {
            val read = reader.read(source, previous) { folders -> publishStatus(myEpoch, ScanStatus.Scanning(folders)) }

            // 2) merge
            val level = read.access
            val merged = LibraryMerger.merge(previous, sourceId, read.failedDirs, read.recognized, clock())
            return Scan(level, merged.copy(library = merged.library.copy(scanAccess = level?.name, leftOut = read.leftOut)))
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
                _status.value = offline(source, e)
            }
            return null
        }
        ifCurrent(myEpoch) { unreadSources -= source.id }

        val level = merged.library.scanAccess?.let(StorageAccess::valueOf)
        if (publishLibrary(myEpoch, store, merged.library, since) == null) return level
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
        val fixes = adoptKeys(myEpoch, merged.library)
        val t2 = System.nanoTime()
        var requestedItems = 0
        val result = enricher.enrich(
            library = merged.library,
            force = force,
            onProgress = { done, total ->
                requestedItems = total
                publishStatus(myEpoch, ScanStatus.Matching(done, total))
            },
            onUpdate = { lib -> publishLibrary(myEpoch, store, lib, since) },
            fixes = fixes,
        )
        log("matching: items=$requestedItems tmdb=${result.availability} time_ms=${ms(t2)}")
        if (!publishResult(myEpoch, store, enricher, result, since)) return level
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

    private class Scan(val level: StorageAccess?, val merged: LibraryMerger.Result)

    private fun Library.filePaths(): Set<String> =
        movies.flatMapTo(HashSet()) { movie -> movie.files.map { it.path } } +
            shows.flatMap { show -> show.episodes.map { it.file.path } }

    /** The files of [previous] that [next] no longer has. */
    private fun missingFiles(previous: Library?, next: Library): Set<String> =
        previous?.filePaths().orEmpty() - next.filePaths()

    /**
     * Saves to [store] and publishes, unless the source changed in the meantime (null = discarded). Every run
     * publishes here: the changes to single titles made after it took its library (number [since]) are applied
     * again, so it does not overwrite them. Then the titles with the same id are joined, if a change was applied
     * or [merge] is set: never before, or a change could not find its title. Returns what was published.
     */
    private suspend fun publishLibrary(
        myEpoch: Int,
        store: LibraryStore,
        library: Library,
        since: Long,
        merge: Boolean = false,
    ): Library? = stateLock.withLock {
        if (!ifCurrent(myEpoch) {}) return@withLock null
        var next = library
        for (change in changes) {
            if (change.seq <= since || change.generation != sourceGeneration) continue
            next = change.patch.applyTo(next) ?: next
        }
        val changed = next !== library
        next = next.withoutRegainedIds()
        if (merge || changed) {
            next = next.copy(
                movies = DuplicateMerger.movies(next.movies).items,
                shows = DuplicateMerger.shows(next.shows).items,
            )
        }
        if (save(store, next)) settleResets(next.sourceId)
        // Checked again: the source may have changed while saving.
        if (ifCurrent(myEpoch) { _library.value = next }) next else null
    }

    /** [publishLibrary] for the end of a matching; false = discarded. */
    private suspend fun publishResult(
        myEpoch: Int,
        store: LibraryStore,
        enricher: MetadataEnricher,
        result: MetadataEnricher.Result,
        since: Long,
    ): Boolean {
        val published = publishLibrary(myEpoch, store, result.unmerged, since, merge = true) ?: return false
        // The matching cached its own copy, older than a title changed meanwhile.
        if (published != result.library) enricher.rememberCurrent(published)
        return true
    }

    /** False if nothing was written. */
    private suspend fun save(store: LibraryStore, library: Library): Boolean {
        return try {
            store.save(library)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Disk full or similar: the library is shown anyway, and saving is retried next time.
            log("saving failed: ${e.javaClass.simpleName}")
            false
        }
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

    private fun readerFor(source: LibrarySource): LibraryReader = when (source) {
        is FileTreeSource -> fileTreeReader
        is ServerSource -> serverReaders.getValue(source.type)
    }

    private fun offline(source: LibrarySource, error: Throwable): ScanStatus.Offline {
        val problem = readerFor(source).problem(source, error)
        return ScanStatus.Offline(clock(), problem.message, problem.kind)
    }

    private suspend fun loadSaved(store: LibraryStore): Library? = stateLock.withLock { loadLocked(store) }

    /** Called under [stateLock]. */
    private suspend fun loadLocked(store: LibraryStore): Library? = try {
        store.load()?.let { it.withPendingResets(loadFixes(it.sourceId)) }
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
        /** A fix or reset is asked again when the language changes while it downloads. */
        const val EDIT_ATTEMPTS = 3
        const val STALE_MS = 15L * 60 * 1000
        /** Before a second listing confirms that files are gone. */
        const val CONFIRM_DELAY_MS = 1_500L
        /** Time given to the system's media index after a drive is mounted. */
        const val INDEX_DELAY_MS = 30_000L
        val DONE: Job = Job().apply { complete() }
    }
}

private fun memoryFixes(): suspend (String) -> FixStore {
    val stores = ConcurrentHashMap<String, MemoryFixStore>()
    return { stores.getOrPut(it) { MemoryFixStore() } }
}
