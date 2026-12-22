package it.homecinema.tv.source

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.smb.SmbServer
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The folder saved by versions before the registry. Not a data class: nothing of it may end up in toString(). */
class LegacyFolder(
    val host: String,
    val share: String,
    val folder: String,
    val username: String,
    val domain: String,
    /** Still encrypted; null for a guest login. */
    val encryptedPassword: String?,
    val guest: Boolean,
)

interface LegacySmb {
    /** Null if nothing is saved. Throws if it cannot be read. */
    suspend fun read(): LegacyFolder?
    suspend fun clear()
}

/** The source each profile has chosen. */
interface SourceChoices {
    fun get(profileId: String): String?
    fun set(profileId: String, sourceId: String)
}

/**
 * A saved source as the screens list it. [server] carries no password (see [SourceRepository.source] for one that
 * can be used); it is null for a local folder, which is [local], and for an entry this version cannot read, which
 * can still be seen and removed.
 */
class SavedSource(val id: String, val type: String, val server: SmbServer?, val local: LocalSource? = null) {
    // The server holds host and user names: they must not end up in a log.
    override fun toString() = "SavedSource($type)"
}

/** The source of who is using the app. */
sealed interface CurrentSource {
    /** The registry could not be read (yet): not "nothing configured", so the library is left as it is. */
    data object Unknown : CurrentSource

    /** [source] null: none is configured. */
    data class Known(val source: LibrarySource?) : CurrentSource
}

/**
 * The registry of sources and which one is in use. One per process (see SourceGraph).
 *
 * A profile uses the source it chose, else the registry's default. A choice that points to a removed source
 * gives no source: it never falls back to another one. The guest starts on the source of the last profile
 * ([profile]); what it chooses is only kept in memory, until the next switch ([resetSession]). It may add a
 * source to the registry, but not remove or change one.
 */
class SourceRepository(
    private val store: SourcesStore,
    private val legacy: LegacySmb,
    private val choices: SourceChoices,
    private val box: SecretBox,
    /** True if the source's library is the one saved before sources had a folder each. */
    private val isLegacy: suspend (sourceId: String) -> Boolean,
    /** Deletes what is kept for sources not in the set. */
    private val sweep: suspend (keep: Set<String>) -> Unit,
    /** The last real profile. */
    private val profile: () -> String,
    private val isGuest: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private var registry: SourcesFile? = null // under mutex; null until read
    private var unsaved = false // under mutex: the registry was built but could not be written yet
    /** Under [mutex]: the file is from a newer version; what is in memory is never written. */
    private var readOnly = false

    /** The guest's choice. */
    @Volatile private var session: LibrarySource? = null

    private val _current = MutableStateFlow<CurrentSource>(CurrentSource.Unknown)
    val current: StateFlow<CurrentSource> = _current.asStateFlow()

    private val _saved = MutableStateFlow<List<SavedSource>>(emptyList())
    /** Every source in the registry, whoever added it; empty until the registry has been read. */
    val saved: StateFlow<List<SavedSource>> = _saved.asStateFlow()

    /** The source with this id, password included, to check it; null if it is not there or not usable. */
    suspend fun source(sourceId: String): LibrarySource? = mutex.withLock {
        val file = attempt { load() } ?: return@withLock null
        file.sources.firstOrNull { it.id == sourceId }?.let { sourceOf(it) }
    }

    /**
     * The saved source [sourceId] becomes the one of the profile in use (for the guest, of this session); null if
     * it is not there. Throws if the choice cannot be made, and then nothing has changed.
     */
    suspend fun use(sourceId: String): LibrarySource? {
        // Who asked, read before any wait, as in [choose].
        val owner = profile()
        val guest = isGuest()
        return mutex.withLock {
            val file = load()
            val source = file.sources.firstOrNull { it.id == sourceId }?.let { sourceOf(it) } ?: return@withLock null
            if (!guest) {
                if (readOnly) throw NewerRegistryException()
                choices.set(owner, sourceId)
            }
            if (profile() == owner && isGuest() == guest) {
                if (guest) session = source
                publish(source)
            } else {
                publish(sourceInUse(file))
            }
            source
        }
    }

    /** Which of [profileIds] read the source [sourceId]. Empty if the registry cannot be read. */
    suspend fun usersOf(sourceId: String, profileIds: List<String>): List<String> = mutex.withLock {
        val file = attempt { load() } ?: return@withLock emptyList()
        profilesUsing(sourceId, profileIds, choices::get, file.defaultId)
    }

    /**
     * Reads the registry if needed and returns the source of who is using the app now. The first time it
     * builds a missing registry from the folder saved by earlier versions. A failure is retried at the next call.
     */
    suspend fun resolve(): CurrentSource = mutex.withLock {
        val file = attempt { load() } ?: return@withLock _current.value
        publish(sourceInUse(file))
    }

    /**
     * True if [source] is still what who is using the app reads. To be asked after a wait during which the
     * profile may have changed or the source may have been removed, before showing its library.
     */
    suspend fun stillInUse(source: LibrarySource): Boolean =
        (resolve() as? CurrentSource.Known)?.source?.sameAccess(source) == true

    /**
     * [server] becomes the source of the profile in use. Throws if the registry cannot be read or written,
     * and then nothing has changed.
     */
    suspend fun choose(server: SmbServer): LibrarySource {
        val source = SmbSource(server)
        return choose(source) { old -> entryOf(server, source.id, old) }
    }

    /** As [choose], for a folder of local storage. */
    suspend fun chooseLocal(source: LocalSource): LibrarySource = choose(source) { old ->
        SourceEntry(
            id = source.id,
            type = SourceEntry.TYPE_LOCAL,
            fields = mapOf(VOLUME_ID to source.volumeId, VOLUME_LABEL to source.volumeLabel, FOLDER to source.folder),
            lastScanAccess = old?.lastScanAccess,
            addedMs = old?.addedMs ?: clock(),
        )
    }

    private suspend fun choose(source: LibrarySource, entryFor: suspend (old: SourceEntry?) -> SourceEntry): LibrarySource {
        // Who asked, read before any wait: the profile may change while the registry is being written.
        val owner = profile()
        val guest = isGuest()
        return mutex.withLock { chooseFor(owner, guest, source, entryFor) }
    }

    /** Under [mutex]. */
    private suspend fun chooseFor(
        owner: String,
        guest: Boolean,
        source: LibrarySource,
        entryFor: suspend (old: SourceEntry?) -> SourceEntry,
    ): LibrarySource {
        val file = load() // never write over a registry that has not been read
        val old = file.sources.firstOrNull { it.id == source.id }
        if (!guest || old == null) {
            if (readOnly) throw NewerRegistryException()
            val entry = entryFor(old)
            val sources = if (old == null) {
                file.sources + entry
            } else {
                file.sources.map { if (it.id == entry.id) entry else it }
            }
            commit(file.copy(sources = sources, defaultId = file.defaultId ?: source.id.takeUnless { guest }))
        }
        if (!guest) choices.set(owner, source.id)
        if (profile() == owner && isGuest() == guest) {
            if (guest) session = source
            publish(source)
        } else {
            registry?.let { publish(sourceInUse(it)) }
        }
        return source
    }

    /**
     * Deletes a source and its password; false for the guest, or if it is not there. [onRemoved] runs as soon
     * as the registry no longer has it. Throws if the registry cannot be read or written.
     */
    suspend fun remove(sourceId: String, onRemoved: () -> Unit = {}): Boolean = mutex.withLock {
        if (isGuest()) return@withLock false
        val file = load()
        if (file.sources.none { it.id == sourceId }) return@withLock false
        val next = file.copy(
            sources = file.sources.filterNot { it.id == sourceId },
            defaultId = file.defaultId.takeIf { it != sourceId },
        )
        commit(next)
        onRemoved()
        publish(sourceInUse(next))
        // If this fails, or the process dies here, the next start finishes it (see load).
        attempt { clearLegacy { it == sourceId } }
        true
    }

    /** A new profile keeps the source in use now. Nothing is saved if there is none. */
    suspend fun saveChoiceFor(profileId: String) {
        mutex.withLock {
            val file = attempt { load() } ?: return@withLock
            // A choice made from a partial view would hide the newer version's default after an upgrade.
            if (readOnly) return@withLock
            val id = sourceInUse(file)?.id ?: return@withLock
            choices.set(profileId, id)
        }
    }

    /** Someone else is using the app: the guest's choice is over. */
    fun resetSession() {
        session = null
    }

    /** Under [mutex]. */
    private suspend fun load(): SourcesFile {
        registry?.let {
            if (unsaved) attempt { commit(it) }
            return it
        }
        val saved = try {
            store.load()
        } catch (_: NewerRegistryException) {
            // After a downgrade: the old folder is all this version can use. Nothing is written, swept or cleared.
            val built = migrate(decideOwner = false)
            adopt(built)
            readOnly = true
            return built
        }
        if (saved == null) {
            // Missing or set aside: one atomic write, so it either happens whole or is redone. If it cannot be
            // written, what was read is used all the same and the write is retried.
            val built = migrate()
            adopt(built)
            unsaved = true
            attempt { commit(built) }
            return built
        }
        adopt(saved)
        // Only a registry that has never been lost says which sources no longer exist.
        if (attempt { store.wasQuarantined() } == false) {
            val ids = saved.sources.mapTo(HashSet()) { it.id }
            attempt { clearLegacy { it !in ids } }
            attempt { sweep(ids) }
        }
        return saved
    }

    /** A read failure throws, so that nothing is written. */
    private suspend fun migrate(decideOwner: Boolean = true): SourcesFile {
        val old = legacy.read() ?: return SourcesFile()
        val id = idOf(old)
        val entry = SourceEntry(
            id = id,
            type = SourceEntry.TYPE_SMB,
            fields = fieldsOf(old.host, old.share, old.folder, old.username, old.domain, old.guest),
            password = old.encryptedPassword,
            legacyStore = decideOwner && isLegacy(id),
            addedMs = clock(),
        )
        return SourcesFile(defaultId = id, sources = listOf(entry))
    }

    private suspend fun clearLegacy(removed: (String) -> Boolean) {
        val old = legacy.read() ?: return
        if (removed(idOf(old))) legacy.clear()
    }

    private fun idOf(old: LegacyFolder): String =
        sourceIdOf(SmbServer(old.host, old.share, old.folder, "", "", "", old.guest))

    private suspend fun entryOf(server: SmbServer, id: String, old: SourceEntry?): SourceEntry = SourceEntry(
        id = id,
        type = SourceEntry.TYPE_SMB,
        fields = fieldsOf(server.host, server.share, server.folder, server.username, server.domain, server.guest),
        // A guest login keeps no user and no password at all.
        password = if (server.guest) null else withContext(ioDispatcher) { box.encrypt(server.password) },
        legacyStore = old?.legacyStore ?: isLegacy(id),
        lastScanAccess = old?.lastScanAccess,
        addedMs = old?.addedMs ?: clock(),
    )

    private fun fieldsOf(host: String, share: String, folder: String, user: String, domain: String, guest: Boolean) =
        buildMap {
            put(HOST, host)
            put(SHARE, share)
            put(FOLDER, folder)
            if (guest) {
                put(GUEST, "true")
            } else {
                put(USERNAME, user)
                put(DOMAIN, domain)
            }
        }

    /** Under [mutex]. */
    private suspend fun sourceInUse(file: SourcesFile): LibrarySource? {
        val guest = isGuest()
        val chosen = session.takeIf { guest }
        if (chosen != null && file.sources.any { it.id == chosen.id }) return chosen
        val id = choices.get(profile()) ?: file.defaultId
        return file.sources.firstOrNull { it.id == id }?.let { sourceOf(it) }
    }

    /** Null for a type this version does not know. */
    private suspend fun sourceOf(entry: SourceEntry): LibrarySource? {
        if (entry.type == SourceEntry.TYPE_LOCAL) return localOf(entry)
        // Undecryptable: the folder is kept and an empty password asks to sign in again.
        val password = entry.password?.takeUnless { entry.fields[GUEST] == "true" }?.let { stored ->
            attempt { withContext(ioDispatcher) { box.decrypt(stored) } }
        }
        return serverOf(entry, password.orEmpty())?.let(::SmbSource)
    }

    /** Null for an entry without a volume or a folder. */
    private fun localOf(entry: SourceEntry): LocalSource? = LocalSource(
        volumeId = entry.fields[VOLUME_ID] ?: return null,
        volumeLabel = entry.fields[VOLUME_LABEL].orEmpty(),
        folder = entry.fields[FOLDER] ?: return null,
    )

    /** Null for a type this version does not know, or an entry without a host or a share. */
    private fun serverOf(entry: SourceEntry, password: String): SmbServer? {
        if (entry.type != SourceEntry.TYPE_SMB) return null
        return SmbServer(
            host = entry.fields[HOST] ?: return null,
            share = entry.fields[SHARE] ?: return null,
            folder = entry.fields[FOLDER].orEmpty(),
            username = entry.fields[USERNAME].orEmpty(),
            domain = entry.fields[DOMAIN].orEmpty(),
            password = password,
            guest = entry.fields[GUEST] == "true",
        )
    }

    /** Under [mutex]. The file is written and the memory updated together, even if the caller is cancelled. */
    private suspend fun commit(next: SourcesFile) = withContext(NonCancellable) {
        if (readOnly) throw NewerRegistryException()
        store.save(next)
        adopt(next)
        unsaved = false
    }

    /** Under [mutex]. [file] is now the registry in memory. */
    private fun adopt(file: SourcesFile) {
        registry = file
        _saved.value = file.sources.map { entry ->
            val local = if (entry.type == SourceEntry.TYPE_LOCAL) localOf(entry) else null
            SavedSource(entry.id, entry.type, serverOf(entry, password = ""), local)
        }
    }

    /** Under [mutex]. Keeps the published instance while nothing about it changes. */
    private fun publish(source: LibrarySource?): CurrentSource {
        val old = _current.value
        val unchanged = old is CurrentSource.Known &&
            (if (source == null) old.source == null else old.source?.sameAccess(source) == true)
        if (!unchanged) _current.value = CurrentSource.Known(source)
        return _current.value
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    private companion object {
        const val HOST = "host"
        const val SHARE = "share"
        const val FOLDER = "folder"
        const val USERNAME = "username"
        const val DOMAIN = "domain"
        const val GUEST = "guest"
        const val VOLUME_ID = "volumeId"
        const val VOLUME_LABEL = "volumeLabel"
    }
}
