package it.homecinema.tv.user

import it.homecinema.tv.user.model.UserState

/** Store for the user state (favorites, watched, progress), separate from the library store. */
interface UserStateStore {
    /** null if the file does not exist or is unreadable (in that case it has already been set aside as `.bad`). */
    suspend fun load(): UserState?
    suspend fun save(state: UserState)
}
