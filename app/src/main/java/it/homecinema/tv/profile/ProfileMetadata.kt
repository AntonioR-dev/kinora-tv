package it.homecinema.tv.profile

import it.homecinema.tv.library.tmdb.MetadataLanguageSetting

/** The metadata language, which follows the profile whose preferences are in use. */
interface ProfileMetadata {
    /** The language titles and overviews are shown in now. */
    suspend fun effective(): String

    /** Switches to the choice of [profileId]; null: no profile is left. */
    suspend fun use(profileId: String?)

    /** A single language that never changes (for tests). */
    object None : ProfileMetadata {
        override suspend fun effective() = ""
        override suspend fun use(profileId: String?) = Unit
    }
}

class SettingProfileMetadata(private val setting: MetadataLanguageSetting) : ProfileMetadata {
    override suspend fun effective(): String = setting.effective()

    override suspend fun use(profileId: String?) {
        if (profileId == null) setting.reset() else setting.reloadFor(profileId)
    }
}
