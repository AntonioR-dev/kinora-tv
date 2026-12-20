package it.homecinema.tv.profile

import java.io.IOException

/** In-memory registry store (the real one uses Dispatchers.IO, outside virtual time). */
class FakeProfilesStore(var saved: ProfilesFile? = null) : ProfilesStore {
    var saveCount = 0
    var failLoad = false
    var failSave = false
    var quarantined = false

    override suspend fun wasQuarantined() = quarantined

    override suspend fun load(): ProfilesFile? {
        if (failLoad) throw IllegalStateException("outside the contract")
        return saved
    }

    override suspend fun save(file: ProfilesFile) {
        if (failSave) throw IOException("disk full")
        saveCount++
        saved = file
    }
}
