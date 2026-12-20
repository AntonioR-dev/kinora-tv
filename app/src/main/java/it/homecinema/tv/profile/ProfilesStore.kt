package it.homecinema.tv.profile

/** Store of the profile registry. */
interface ProfilesStore {
    /** null if the file does not exist or is unreadable (in that case it has already been set aside as `.bad`). */
    suspend fun load(): ProfilesFile?
    suspend fun save(file: ProfilesFile)
    /** True if a registry was ever set aside as unreadable: what it listed is unknown. */
    suspend fun wasQuarantined(): Boolean
}
