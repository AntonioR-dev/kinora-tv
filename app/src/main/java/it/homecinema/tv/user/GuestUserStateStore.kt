package it.homecinema.tv.user

import it.homecinema.tv.user.model.UserState

/** Store of the guest: always starts empty and writes nothing. */
class GuestUserStateStore : UserStateStore {
    override suspend fun load(): UserState = UserState(profileId = PROFILE_ID)

    override suspend fun save(state: UserState) = Unit

    companion object {
        const val PROFILE_ID = "guest"
    }
}
