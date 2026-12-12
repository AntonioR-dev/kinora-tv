package it.homecinema.tv.library.store

import it.homecinema.tv.library.model.Library

/** Library store. A different implementation (for example Room) can be put behind this interface. */
interface LibraryStore {
    /** The saved library, or null if it is missing or unreadable. */
    suspend fun load(): Library?

    suspend fun save(library: Library)

    /** Deletes the saved library. */
    suspend fun clear()
}
