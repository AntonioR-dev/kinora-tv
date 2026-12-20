package it.homecinema.tv.user

/**
 * One repository per profile id, so there is never a second writer on a state file and switching back to a
 * profile finds the same in-memory state.
 */
class UserRepositoryCache(private val create: (String) -> UserStateRepository) {
    private val repositories = HashMap<String, UserStateRepository>() // under this

    fun get(profileId: String): UserStateRepository =
        synchronized(this) { repositories.getOrPut(profileId) { create(profileId) } }

    /** Drops the repository and returns it, to be closed; null if it was never created. */
    fun forget(profileId: String): UserStateRepository? = synchronized(this) { repositories.remove(profileId) }
}
