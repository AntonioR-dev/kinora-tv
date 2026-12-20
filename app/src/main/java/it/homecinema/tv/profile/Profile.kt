package it.homecinema.tv.profile

import kotlinx.serialization.Serializable

/** The profile registry, saved in `filesDir/profiles/profiles.json`. */
@Serializable
data class ProfilesFile(
    val version: Int = 1,
    /** Creation order = display order. */
    val profiles: List<Profile> = emptyList(),
    val lastProfileId: String? = null,
    /** True once the "default" id (which owns the data saved before profiles existed) has been issued. */
    val legacyClaimed: Boolean = false,
    /** Ids "p1", "p2", ... are never reused. */
    val nextId: Int = 1,
)

@Serializable
data class Profile(
    val id: String,
    val name: String,
    /** Stable avatar art id; null = the initial of the name. */
    val avatar: String? = null,
    /** Stable palette id. */
    val color: String,
    val createdMs: Long,
)
