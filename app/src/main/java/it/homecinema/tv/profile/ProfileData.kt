package it.homecinema.tv.profile

/** What a profile keeps on the device, outside the registry: its state file and its personal preferences. */
interface ProfileData {
    suspend fun exists(id: String): Boolean
    suspend fun delete(id: String)
    /** Names of the files in the user state folder. */
    suspend fun stateFileNames(): List<String>
    /** Keys of the personal preferences saved for any profile. */
    suspend fun prefKeys(): List<String>

    /** Nothing on the device (for tests). */
    object None : ProfileData {
        override suspend fun exists(id: String) = false
        override suspend fun delete(id: String) = Unit
        override suspend fun stateFileNames() = emptyList<String>()
        override suspend fun prefKeys() = emptyList<String>()
    }
}
