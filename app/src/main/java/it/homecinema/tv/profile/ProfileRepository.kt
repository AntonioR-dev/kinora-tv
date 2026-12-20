package it.homecinema.tv.profile

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The profile registry in memory. Writing the file is the single commit point of every operation: [state]
 * changes only after a successful write.
 */
class ProfileRepository(
    private val store: ProfilesStore,
    /** True if data saved under this profile id is already on the device. */
    private val idInUse: suspend (String) -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(ProfilesFile())
    val state: StateFlow<ProfilesFile> = _state.asStateFlow()

    private var loaded = false // under mutex
    private var readOnly = false // under mutex
    private var quarantined = false // under mutex

    /** Reads the registry once. Missing or unreadable file: empty registry. */
    suspend fun load(): ProfilesFile = mutex.withLock {
        ensureLoaded()
        _state.value
    }

    /**
     * Creates a profile; null if there is no room or the name is not valid (see [ProfileRules]).
     * Throws if the registry cannot be written, leaving it unchanged.
     */
    suspend fun create(name: String, avatar: String? = null, color: String? = null): Profile? = mutex.withLock {
        ensureLoaded()
        val current = _state.value
        if (!ProfileRules.canAdd(current) || ProfileRules.validateName(name, current.profiles) != null) return@withLock null
        val (next, profile) = ProfileRules.add(
            freeIds(current), name, avatar, color ?: ProfileRules.defaultColor(current.profiles), clock(),
        )
        commit(next)
        profile
    }

    /**
     * [current] adjusted so that the next id issued does not adopt existing data. The first profile ever
     * created takes "default" and its data, unless a registry was lost: then nobody knows whose it is.
     */
    private suspend fun freeIds(current: ProfilesFile): ProfilesFile {
        if (!current.legacyClaimed && !(quarantined && idInUse(ProfileKeys.DEFAULT_ID))) return current
        var next = current.nextId
        while (idInUse("p$next")) next++
        return current.copy(legacyClaimed = true, nextId = next)
    }

    /**
     * Changes name, avatar and color; null if the profile does not exist or the name is not valid.
     * Throws if the registry cannot be written, leaving it unchanged.
     */
    suspend fun update(id: String, name: String, avatar: String?, color: String): Profile? = mutex.withLock {
        ensureLoaded()
        val current = _state.value
        val old = current.profiles.firstOrNull { it.id == id } ?: return@withLock null
        if (ProfileRules.validateName(name, current.profiles, ownId = id) != null) return@withLock null
        val new = old.copy(name = name.trim(), avatar = avatar, color = color)
        commit(current.copy(profiles = current.profiles.map { if (it.id == id) new else it }))
        new
    }

    /**
     * Removes the profile from the registry (its data is the caller's business). False if it is not there.
     * Throws if the registry cannot be written, leaving it unchanged.
     */
    suspend fun remove(id: String): Boolean = mutex.withLock {
        ensureLoaded()
        val current = _state.value
        if (current.profiles.none { it.id == id }) return@withLock false
        commit(
            current.copy(
                profiles = current.profiles.filterNot { it.id == id },
                lastProfileId = current.lastProfileId.takeIf { it != id },
            ),
        )
        true
    }

    /**
     * The registry if it can be trusted to say which profiles exist: it loaded, none was ever lost and
     * the first profile has been created. null otherwise, and then no data may be deleted as orphaned.
     */
    suspend fun trusted(): ProfilesFile? = mutex.withLock {
        ensureLoaded()
        _state.value.takeIf { !readOnly && !quarantined && it.legacyClaimed }
    }

    /** Remembers the last profile used. Ids that are not in the registry are ignored. */
    suspend fun setLast(id: String) {
        mutex.withLock {
            ensureLoaded()
            val current = _state.value
            if (current.lastProfileId == id || current.profiles.none { it.id == id }) return@withLock
            commit(current.copy(lastProfileId = id))
        }
    }

    private suspend fun ensureLoaded() {
        if (loaded) return
        try {
            _state.value = store.load() ?: ProfilesFile()
            quarantined = store.wasQuarantined()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            readOnly = true // outside the contract: no writes, so as not to overwrite a file that may be good
        }
        loaded = true
    }

    private suspend fun commit(next: ProfilesFile) {
        check(!readOnly) { "The profile registry could not be read" }
        store.save(next)
        _state.value = next
    }
}
