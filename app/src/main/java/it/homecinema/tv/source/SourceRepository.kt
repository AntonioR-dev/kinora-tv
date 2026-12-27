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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * The signed-in accounts that the sources of one type of server read with, kept apart from the registry, which
 * holds no secret.
 */
interface ServerAccounts {
    /** Deletes the accounts not in [accountIds]. */
    suspend fun retain(accountIds: Set<String>)

    /** Deletes one account with its tokens. */
    suspend fun remove(accountId: String)

    /** Deletes what is kept of one server of an account that stays. */
    suspend fun removeServer(accountId: String, serverId: String)
}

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
 * can be used); it is null for a local folder, which is [local], for a source on a server, which is [remote], and
 * for an entry this version cannot read, which can still be seen and removed.
 */
class SavedSource(
    val id: String,
    val type: String,
    val server: SmbServer?,
    val local: LocalSource? = null,
    val remote: ServerSource? = null,
) {
    val plex: PlexSource? get() = remote as? PlexSource
    val jellyfin: JellyfinSource? get() = remote as? JellyfinSource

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
 * gives no source: it never falls back to another one. A source on a server is never given to anyone by itself: it is
 * never the default, is not copied to a new profile and the guest does not start on it. The guest starts on the source of the last profile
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
    private val accounts: Map<ServerType, ServerAccounts> = emptyMap(),
) {
    private val mutex = Mutex()
    private var registry: SourcesFile? = null // under mutex; null until read
    private var unsaved = false // under mutex: the registry was built but could not be written yet
    /** Under [mutex]: the file is from a newer version; what is in memory is never written. */
    private var readOnly = false

    /**
     * Under [mutex]: accounts may be cleaned up only by the first attempt to read the registry, before anyone can
     * have signed in: a new account has no source until it is chosen.
     */
    private var accountCleanupDue = true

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

    /** As [choose], for a Plex server whose account is already saved. Not for the guest. */
    suspend fun choosePlex(source: PlexSource): LibrarySource {
        check(!isGuest()) { "the guest cannot add an account" }
        require(source.machineId.isNotEmpty() && source.accountId.isNotEmpty())
        requireSections(source)
        mutex.withLock { accountCleanupDue = false }
        return choose(source) { old ->
            SourceEntry(
                id = source.id,
                type = SourceEntry.TYPE_PLEX,
                fields = plexFields(source),
                addedMs = old?.addedMs ?: clock(),
            )
        }
    }

    /** As [choosePlex], for a Jellyfin server. */
    suspend fun chooseJellyfin(source: JellyfinSource): LibrarySource {
        check(!isGuest()) { "the guest cannot add an account" }
        require(source.serverId.isNotEmpty() && source.userId.isNotEmpty())
        requireSections(source)
        mutex.withLock { accountCleanupDue = false }
        return choose(source) { old ->
            SourceEntry(
                id = source.id,
                type = SourceEntry.TYPE_JELLYFIN,
                fields = jellyfinFields(source),
                addedMs = old?.addedMs ?: clock(),
            )
        }
    }

    /**
     * Changes the libraries read by a saved Plex source, for every profile that uses it. Nobody's choice changes,
     * and the default neither. Returns the source as saved, or null if nothing changed: the same libraries, a
     * source that is not there, or the guest. Throws if the registry cannot be read or written, and then nothing
     * has changed.
     */
    suspend fun setPlexLibraries(source: PlexSource): PlexSource? =
        setLibraries(source, plexFields(source))

    /** As [setPlexLibraries], for a Jellyfin source. */
    suspend fun setJellyfinLibraries(source: JellyfinSource): JellyfinSource? =
        setLibraries(source, jellyfinFields(source))

    private suspend fun <T : ServerSource> setLibraries(source: T, fields: Map<String, String>): T? {
        requireSections(source)
        // Read before any wait, as in [choose].
        val guest = isGuest()
        if (guest) return null
        return mutex.withLock {
            val file = load()
            val old = file.sources.firstOrNull { it.id == source.id && it.type == source.type.entryType }
                ?: return@withLock null
            if (remoteOf(source.type, old)?.sections == source.sections) return@withLock null
            if (readOnly) throw NewerRegistryException()
            val entry = old.copy(fields = old.fields - SECTION_NAMES + fields)
            val next = file.copy(sources = file.sources.map { if (it.id == entry.id) entry else it })
            withContext(NonCancellable) {
                commit(next)
                publish(sourceInUse(next))
            }
            source
        }
    }

    /** Saved as one string: see [plexOf]. */
    private fun requireSections(source: ServerSource) =
        require(source.sections.isNotEmpty() && source.sections.none { it.isEmpty() || SECTION_SEPARATOR in it })

    /** Strings only: a value of another kind would make earlier versions set the whole registry aside. */
    private fun plexFields(source: PlexSource): Map<String, String> = buildMap {
        put(MACHINE_ID, source.machineId)
        put(ACCOUNT_ID, source.accountId)
        putServer(source)
    }

    private fun jellyfinFields(source: JellyfinSource): Map<String, String> = buildMap {
        put(SERVER_ID, source.serverId)
        put(USER_ID, source.userId)
        putServer(source)
    }

    private fun MutableMap<String, String>.putServer(source: ServerSource) {
        put(SERVER_NAME, source.serverName)
        put(SECTIONS, source.sections.sorted().joinToString(SECTION_SEPARATOR))
        // A JSON array inside the string: a name may hold any character.
        if (source.sectionNames.isNotEmpty()) put(SECTION_NAMES, Json.encodeToString(NAMES, source.sectionNames))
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
            val newDefault = source.id.takeUnless { guest || source is ServerSource }
            commit(file.copy(sources = sources, defaultId = file.defaultId ?: newDefault))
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
     * Deletes a source and its password or account tokens; false for the guest, or if it is not there. [onRemoved] runs as soon
     * as the registry no longer has it. Throws if the registry cannot be read or written.
     */
    suspend fun remove(sourceId: String, onRemoved: () -> Unit = {}): Boolean = mutex.withLock {
        if (isGuest()) return@withLock false
        val file = load()
        val removed = file.sources.firstOrNull { it.id == sourceId } ?: return@withLock false
        val next = file.copy(
            sources = file.sources.filterNot { it.id == sourceId },
            defaultId = file.defaultId.takeIf { it != sourceId },
        )
        // All or nothing: a caller cancelled half way would leave the tokens of the removed source behind.
        withContext(NonCancellable) {
            commit(next)
            onRemoved()
            publish(sourceInUse(next))
            // If this fails, or the process dies here, the next start finishes it (see load).
            attempt { clearLegacy { it == sourceId } }
            attempt { forgetAccount(removed, next) }
        }
        true
    }

    /** A new profile keeps the source in use now. Nothing is saved if there is none. */
    suspend fun saveChoiceFor(profileId: String) {
        mutex.withLock {
            val file = attempt { load() } ?: return@withLock
            // A choice made from a partial view would hide the newer version's default after an upgrade.
            if (readOnly) return@withLock
            val source = sourceInUse(file) ?: return@withLock
            if (source !is ServerSource) choices.set(profileId, source.id)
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
        val cleanAccounts = accountCleanupDue
        accountCleanupDue = false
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
            // An account left without a source: after a crash, or a removal made by an earlier version.
            if (cleanAccounts) {
                for ((type, cleaner) in accounts) attempt { accountsInUse(saved, type)?.let { cleaner.retain(it) } }
            }
        }
        return saved
    }

    /**
     * The accounts the entries of [type] in [file] name; null if one of them does not say, so none can be judged
     * unused.
     */
    private fun accountsInUse(file: SourcesFile, type: ServerType): Set<String>? {
        val entries = file.sources.filter { it.type == type.entryType }
        val ids = entries.mapNotNull { accountOf(type, it) }
        return if (ids.size == entries.size) ids.toSet() else null
    }

    /** What [removed] alone used of its account; the account itself goes with its last source. */
    private suspend fun forgetAccount(removed: SourceEntry, left: SourcesFile) {
        val type = ServerType.of(removed.type) ?: return
        val cleaner = accounts[type] ?: return
        val accountId = accountOf(type, removed) ?: return
        val inUse = accountsInUse(left, type) ?: return
        if (accountId !in inUse) {
            cleaner.remove(accountId)
        } else {
            // The id of a source is its server and account, so no other source reads this pair.
            removed.fields[serverFieldOf(type)]?.let { cleaner.removeServer(accountId, it) }
        }
    }

    /** The account an entry of [type] reads with, as its [ServerAccounts] knows it; null if it does not say. */
    private fun accountOf(type: ServerType, entry: SourceEntry): String? {
        fun field(name: String) = entry.fields[name]?.takeIf(String::isNotEmpty)
        return when (type) {
            ServerType.PLEX -> field(ACCOUNT_ID)
            // One user of one server: the same user id may exist on two servers.
            ServerType.JELLYFIN -> jellyfinAccountId(field(SERVER_ID) ?: return null, field(USER_ID) ?: return null)
        }
    }

    /** The field of an entry of [type] that names its server. */
    private fun serverFieldOf(type: ServerType): String = when (type) {
        ServerType.PLEX -> MACHINE_ID
        ServerType.JELLYFIN -> SERVER_ID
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
        // By the type saved: an entry that cannot be read is still one of a server.
        fun onServer(id: String) = file.sources.any { it.id == id && ServerType.of(it.type) != null }
        // The guest never starts on the server source of the last profile.
        val own = choices.get(profile())?.takeUnless { guest && onServer(it) }
        val id = own ?: file.defaultId?.takeUnless(::onServer)
        return file.sources.firstOrNull { it.id == id }?.let { sourceOf(it) }
    }

    /** Null for a type this version does not know. */
    private suspend fun sourceOf(entry: SourceEntry): LibrarySource? {
        if (entry.type == SourceEntry.TYPE_LOCAL) return localOf(entry)
        ServerType.of(entry.type)?.let { return remoteOf(it, entry) }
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

    /** Null for an entry that cannot be used. */
    private fun remoteOf(type: ServerType, entry: SourceEntry): ServerSource? = when (type) {
        ServerType.PLEX -> plexOf(entry)
        ServerType.JELLYFIN -> jellyfinOf(entry)
    }

    /** Null for an entry without a server, an account or a library: no library named never means all of them. */
    private fun plexOf(entry: SourceEntry): PlexSource? {
        val sections = sectionsOf(entry)
        if (sections.isEmpty()) return null
        return PlexSource(
            machineId = entry.fields[MACHINE_ID]?.takeIf(String::isNotEmpty) ?: return null,
            accountId = entry.fields[ACCOUNT_ID]?.takeIf(String::isNotEmpty) ?: return null,
            serverName = entry.fields[SERVER_NAME].orEmpty(),
            sections = sections,
            sectionNames = sectionNamesOf(entry),
        )
    }

    /** As [plexOf]: null without a server, a user or a library. */
    private fun jellyfinOf(entry: SourceEntry): JellyfinSource? {
        val sections = sectionsOf(entry)
        if (sections.isEmpty()) return null
        return JellyfinSource(
            serverId = entry.fields[SERVER_ID]?.takeIf(String::isNotEmpty) ?: return null,
            userId = entry.fields[USER_ID]?.takeIf(String::isNotEmpty) ?: return null,
            serverName = entry.fields[SERVER_NAME].orEmpty(),
            sections = sections,
            sectionNames = sectionNamesOf(entry),
        )
    }

    private fun sectionsOf(entry: SourceEntry): Set<String> =
        entry.fields[SECTIONS].orEmpty().split(SECTION_SEPARATOR).filter(String::isNotEmpty).toSet()

    /** Only for display: unreadable names do not make the source unusable. */
    private fun sectionNamesOf(entry: SourceEntry): List<String> = entry.fields[SECTION_NAMES]
        ?.let { runCatching { Json.decodeFromString(NAMES, it) }.getOrNull() }.orEmpty()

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
            val remote = ServerType.of(entry.type)?.let { remoteOf(it, entry) }
            SavedSource(entry.id, entry.type, serverOf(entry, password = ""), local, remote)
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
        const val MACHINE_ID = "machineId"
        const val ACCOUNT_ID = "accountId"
        const val SERVER_ID = "serverId"
        const val USER_ID = "userId"
        const val SERVER_NAME = "serverName"
        const val SECTIONS = "sections"
        const val SECTION_SEPARATOR = ","
        const val SECTION_NAMES = "sectionNames"
        val NAMES = ListSerializer(String.serializer())
    }
}
