package it.homecinema.tv.profile

/**
 * Names of the personal preferences of a profile. The "default" profile keeps the keys used before
 * profiles existed, so nothing has to be copied or moved.
 */
object ProfileKeys {
    const val DEFAULT_ID = "default"

    fun key(base: String, profileId: String): String = if (profileId == DEFAULT_ID) base else "$base@$profileId"
}
