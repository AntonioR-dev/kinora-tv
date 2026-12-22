package it.homecinema.tv.profile

import it.homecinema.tv.user.UserStateRepository
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Who is using the app. */
sealed interface Active {
    data class User(val profile: Profile) : Active
    data object Guest : Active
}

/**
 * [needsRecreate]: the new profile's interface language is not the one the activity is showing.
 * [metadataChanged]: its metadata language is not the one the library was shown in, so a rematch is due.
 */
data class SwitchOutcome(val needsRecreate: Boolean, val metadataChanged: Boolean = false)

/**
 * The profile in use and its user state. One per process (see [ProfileGraph]), so it survives an activity
 * recreation.
 *
 * [repositoryFor] must return the same instance for the same id; [guestRepository] a new, empty one at every
 * call. [languageOf] is the interface language a profile actually shows (resolved, so "System" and the same
 * explicit language compare equal); [onGuestChanged] is told at every switch
 * whether the guest is in use.
 */
class ProfileSession(
    private val registry: ProfileRepository,
    private val owner: OwnerStorage,
    private val repositoryFor: (String) -> UserStateRepository,
    private val guestRepository: () -> UserStateRepository,
    private val languageOf: (String) -> String,
    private val onGuestChanged: (Boolean) -> Unit = {},
    private val data: ProfileData = ProfileData.None,
    /** Closes a deleted profile's repository: it must not write any more. */
    private val forget: suspend (String) -> Unit = {},
    private val metadata: ProfileMetadata = ProfileMetadata.None,
    /** Told the id of every new profile, once it is in the registry. */
    private val onCreated: suspend (String) -> Unit = {},
) {
    private val mutex = Mutex()
    private var swept = false // under mutex
    /** The metadata language of a deleted profile, which the library is still in. Under [mutex]. */
    private var leftLanguage: String? = null

    private val _active = MutableStateFlow<Active?>(null)
    /** null = nobody has been selected yet. */
    val active: StateFlow<Active?> = _active.asStateFlow()

    private val _userRepo = MutableStateFlow<UserStateRepository?>(null)
    val userRepo: StateFlow<UserStateRepository?> = _userRepo.asStateFlow()

    private val _epoch = MutableStateFlow(0)
    /** Incremented on every switch. */
    val epoch: StateFlow<Int> = _epoch.asStateFlow()

    /** The profile registry; filled by [loadProfiles]. */
    val profiles: StateFlow<ProfilesFile> = registry.state

    /** Reads the registry and, once per process, finishes the deletions a crash interrupted. */
    suspend fun loadProfiles() {
        mutex.withLock {
            registry.load()
            if (swept) return@withLock
            swept = true
            attempt {
                ProfileSweep.orphans(registry.trusted(), data.stateFileNames(), data.prefKeys()).forEach { id ->
                    attempt { data.delete(id) }
                }
            }
        }
    }

    /** See [ProfileRules.legacyDataAlive]. */
    suspend fun legacyDataAlive(): Boolean = ProfileRules.legacyDataAlive(registry.load())

    /**
     * Changes the profile in use (the only one that can be edited); null if there is none or the name is
     * not valid. Throws if the registry cannot be written.
     */
    suspend fun updateActive(name: String, avatar: String?, color: String): Profile? = mutex.withLock {
        val user = _active.value as? Active.User ?: return@withLock null
        registry.update(user.profile.id, name, avatar, color)?.also { _active.value = Active.User(it) }
    }

    /**
     * Deletes the profile in use with all its data and signs out; null if no profile is in use.
     * Throws if the registry cannot be written, and then nothing has changed.
     * [SwitchOutcome.needsRecreate]: the interface language left is not the one the activity is showing.
     */
    suspend fun deleteActive(): SwitchOutcome? = mutex.withLock {
        val id = (_active.value as? Active.User)?.profile?.id ?: return@withLock null
        val shown = languageOf(id)
        val language = attempt { metadata.effective() }
        if (!registry.remove(id)) return@withLock null // the commit point
        withContext(NonCancellable) {
            signOut() // no flush: the profile's data is going away
            attempt { forget(id) }
            attempt { data.delete(id) }
            // The preferences of a remaining profile become the live ones (the picker shows its language).
            val next = registry.state.value.profiles.firstOrNull()?.id
            if (next != null) owner.setOwner(next) else owner.clear()
            attempt { metadata.use(next) }
            leftLanguage = language
            SwitchOutcome(needsRecreate = languageOf(next ?: ProfileKeys.DEFAULT_ID) != shown)
        }
    }

    /**
     * Creates a profile without selecting it; null if the name is not valid or there is no room. Throws if
     * the registry cannot be written. The first profile ever created owns the data saved before profiles.
     */
    suspend fun createProfile(name: String, avatar: String?, color: String): Profile? =
        registry.create(name, avatar, color)?.also { profile -> attempt { onCreated(profile.id) } }

    suspend fun select(target: Active): SwitchOutcome = mutex.withLock { switchTo(target) }

    /**
     * Nobody is selected any more: the next access goes through the picker again. Returns the repository that
     * was in use, which the caller flushes (null if nobody was selected).
     */
    fun signOut(): UserStateRepository? {
        val outgoing = _userRepo.value ?: return null
        onGuestChanged(false)
        _active.value = null
        _userRepo.value = null
        _epoch.value += 1
        return outgoing
    }

    /** Under [mutex]. */
    private suspend fun switchTo(target: Active): SwitchOutcome {
        // A failed write stays pending in that repository, which is cached and retries later.
        attempt { _userRepo.value?.flush() }
        // All or nothing: a cancellation in between would leave the old profile on screen with the new one's
        // preferences live.
        return withContext(NonCancellable) {
            var needsRecreate = false
            // Read before the owner changes: "same as the interface" follows the owner's interface language.
            val before = leftLanguage ?: attempt { metadata.effective() }
            val repository = when (target) {
                is Active.User -> {
                    val id = target.profile.id
                    val shown = languageOf(owner.owner() ?: ProfileKeys.DEFAULT_ID)
                    needsRecreate = languageOf(id) != shown
                    owner.setOwner(id)
                    attempt { metadata.use(id) }
                    attempt { registry.setLast(id) }
                    repositoryFor(id)
                }
                // The owner stays: the guest reads the last profile's languages and subtitle style.
                Active.Guest -> guestRepository()
            }
            repository.start()
            onGuestChanged(target == Active.Guest)
            _active.value = target
            _userRepo.value = repository
            _epoch.value += 1
            val after = attempt { metadata.effective() }
            leftLanguage = null
            SwitchOutcome(needsRecreate, metadataChanged = before != null && after != null && before != after)
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
}
