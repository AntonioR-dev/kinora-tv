package it.homecinema.tv.source

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.plex.AccountToken
import it.homecinema.tv.data.plex.PlexAccount
import it.homecinema.tv.data.plex.PlexAccountStore
import it.homecinema.tv.data.plex.SavedServer
import it.homecinema.tv.data.plex.ServerToken
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.store.SourceStores
import java.io.File
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Plex entries in the registry and the cleanup of their accounts, on a real folder. All values are invented. */
class PlexSourceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private object NoLegacy : LegacySmb {
        override suspend fun read(): LegacyFolder? = null
        override suspend fun clear() = Unit
    }

    private class FakeChoices : SourceChoices {
        val map = HashMap<String, String>()
        override fun get(profileId: String) = map[profileId]
        override fun set(profileId: String, sourceId: String) {
            map[profileId] = sourceId
        }
    }

    private class FakeBox : SecretBox {
        override fun encrypt(plain: String) = "enc:" + Base64.getEncoder().encodeToString(plain.toByteArray())
        override fun decrypt(stored: String) = String(Base64.getDecoder().decode(stored.removePrefix("enc:")))
    }

    private val choices = FakeChoices()
    private val box = FakeBox()
    private var guest = false
    private var failAccounts = false

    private val file by lazy { JsonSourceStore.fileFor(folder.root) }
    private val bad by lazy { File(file.path + ".bad") }
    private val accountsFile by lazy { PlexAccountStore.fileFor(folder.root) }
    private val accounts by lazy { PlexAccountStore(accountsFile, box) }

    /** A new process. */
    private fun repository(): SourceRepository {
        val stores = SourceStores(File(folder.root, "library"))
        return SourceRepository(
            store = JsonSourceStore(file),
            legacy = NoLegacy,
            choices = choices,
            box = box,
            isLegacy = stores::isLegacy,
            sweep = stores::sweep,
            profile = { "default" },
            isGuest = { guest },
            clock = { 42L },
            accounts = mapOf(ServerType.PLEX to object : ServerAccounts {
                private fun check() {
                    if (failAccounts) throw IOException("disk full")
                }
                override suspend fun retain(accountIds: Set<String>) {
                    check()
                    accounts.retain(accountIds)
                }
                override suspend fun remove(accountId: String) {
                    check()
                    accounts.remove(accountId)
                }
                override suspend fun removeServer(accountId: String, serverId: String) {
                    check()
                    accounts.removeServer(accountId, serverId)
                }
            }),
        )
    }

    private fun plex(
        machine: String = "machine-a",
        account: String = "account-a",
        sections: Set<String> = setOf("2", "1"),
        name: String = "Test server",
    ) = PlexSource(machine, account, name, sections)

    private val smb = SmbServer("TEST-PC", "Video", "Movies", "testuser", "", "testpass")
    private val local = LocalSource("1234-ABCD", "Stick", "Films")

    private fun signIn(account: String, vararg machines: String) = runBlocking {
        accounts.save(
            PlexAccount(
                account, "client-$account", AccountToken("token-$account"),
                machines.map { SavedServer(it, ServerToken("server-token-$it"), null) },
            ),
        )
    }

    private fun accountIds() = runBlocking { accounts.load().map { it.accountId }.toSet() }

    private fun saved(): SourcesFile = runBlocking { JsonSourceStore(file).load()!! }

    private fun write(vararg entries: SourceEntry) = runBlocking {
        JsonSourceStore(file).save(SourcesFile(sources = entries.toList()))
    }

    private fun entry(id: String, type: String, vararg fields: Pair<String, String>) =
        SourceEntry(id = id, type = type, fields = fields.toMap())

    @Test
    fun `plex ids are pinned and depend on the server and the account only`() {
        // Stored inside saved libraries: these literals must never be updated to follow the code.
        assertEquals("p-d54cfe52407c6546", plex().id)
        assertEquals(plex().id, plex(sections = setOf("7"), name = "Renamed").id)
        assertNotEquals(plex().id, plex(account = "account-b").id)
        assertNotEquals(plex().id, plex(machine = "machine-b").id)
        assertTrue(plex().sameAccess(plex(sections = setOf("1", "2"), name = "Renamed")))
        assertFalse(plex().sameAccess(plex(sections = setOf("1"))))
        assertFalse(isNetworkId(plex().id))
    }

    @Test
    fun `an entry holds only strings and no secret, and is read back`() = runBlocking {
        signIn("account-a", "machine-a")
        repository().choosePlex(plex())

        val tree = Json.parseToJsonElement(file.readText()).jsonObject
        assertEquals("1", tree.getValue("version").jsonPrimitive.content)
        val written = tree.getValue("sources").jsonArray.single().jsonObject
        assertEquals(setOf("id", "type", "fields", "legacyStore", "addedMs"), written.keys)
        val fields = written.getValue("fields") as JsonObject
        assertTrue(fields.values.all { it is JsonPrimitive && it.isString })
        assertEquals("1,2", fields.getValue("sections").jsonPrimitive.content)
        assertFalse(file.readText().contains("token"))
        assertFalse(saved().sources.single().legacyStore)

        val repo = repository()
        val now = repo.resolve() as CurrentSource.Known
        assertTrue(now.source!!.sameAccess(plex()))
        assertEquals("Test server", (now.source as PlexSource).serverName)
        val listed = repo.saved.value.single()
        assertNull(listed.server)
        assertNull(listed.local)
        for (value in listOf("machine-a", "account-a", "Test server")) {
            assertFalse(now.toString().contains(value))
            assertFalse(listed.toString().contains(value))
            assertFalse(saved().sources.single().toString().contains(value))
        }
    }

    @Test
    fun `two accounts on one server give two sources and other libraries keep the entry`() = runBlocking {
        val repo = repository()
        repo.choosePlex(plex())
        repo.choosePlex(plex(account = "account-b"))
        repo.choosePlex(plex(sections = setOf("9")))

        assertEquals(2, saved().sources.size)
        assertEquals("9", saved().sources.first().fields["sections"])
    }

    @Test
    fun `smb and local entries are unchanged by adding and removing a plex one`() = runBlocking {
        val repo = repository()
        repo.choose(smb)
        repo.chooseLocal(local)
        val before = saved()

        repo.choosePlex(plex())
        assertEquals(before.sources, saved().sources.dropLast(1))
        assertEquals(before.defaultId, saved().defaultId)
        assertTrue(repo.remove(plex().id))

        assertEquals(before, saved())
        assertFalse("no account file is made", accountsFile.parentFile!!.exists())
    }

    @Test
    fun `an entry of a type this version does not know is kept`() = runBlocking {
        // What the release before Plex does with a plex entry.
        val unknown = entry("x-1", "later", "accountId" to "account-a", "sections" to "1,2")
        write(unknown)

        val repo = repository()
        repo.resolve()
        repo.choose(smb)
        repo.remove(SmbSource(smb).id)

        assertEquals(listOf(unknown), saved().sources)
    }

    @Test
    fun `the guest cannot add a plex source and libraries must be named`() = runBlocking {
        guest = true
        try {
            repository().choosePlex(plex())
            fail()
        } catch (_: IllegalStateException) {
        }
        guest = false
        for (sections in listOf(emptySet(), setOf(""), setOf("1,2"))) {
            try {
                repository().choosePlex(plex(sections = sections))
                fail()
            } catch (_: IllegalArgumentException) {
            }
        }
        assertFalse(file.exists())
    }

    @Test
    fun `an entry without a server, an account or a library cannot be used`() = runBlocking {
        val full = mapOf("machineId" to "m", "accountId" to "a", "sections" to "1")
        for (missing in full.keys) {
            write(SourceEntry("p-1", "plex", full - missing))
            assertNull((repository().resolve() as CurrentSource.Known).source)
            assertNull(repository().source("p-1"))
        }
    }

    @Test
    fun `at start the accounts without a source are deleted`() = runBlocking {
        signIn("account-a", "machine-a")
        signIn("account-b", "machine-a")
        repository().choosePlex(plex())

        repository().resolve()

        assertEquals(setOf("account-a"), accountIds())
    }

    @Test
    fun `an account just signed in survives the first read made to choose its source`() = runBlocking {
        repository().choose(smb)
        signIn("account-a", "machine-a")

        repository().choosePlex(plex())

        assertEquals(AccountToken("token-account-a"), accounts.load().single().token)
    }

    @Test
    fun `an account is not cleaned up by a later attempt to read the registry`() = runBlocking {
        file.mkdirs() // cannot be read
        val repo = repository()
        assertEquals(CurrentSource.Unknown, repo.resolve())
        file.delete()
        repository().choose(smb)
        signIn("account-a", "machine-a")

        repo.resolve()
        assertEquals(setOf("account-a"), accountIds())

        repository().resolve()
        assertEquals(emptySet<String>(), accountIds())
    }

    @Test
    fun `after a set aside registry a removal still deletes the account of its source only`() = runBlocking {
        file.parentFile!!.mkdirs()
        file.writeText("broken")
        signIn("account-a", "machine-a")
        signIn("unrelated", "machine-a")
        val repo = repository()
        repo.resolve()
        repo.choosePlex(plex())
        assertTrue(bad.exists())

        repo.remove(plex().id)

        assertEquals(setOf("unrelated"), accountIds())
    }

    @Test
    fun `nothing is deleted after a set aside registry`() = runBlocking {
        signIn("account-a", "machine-a")
        file.parentFile!!.mkdirs()
        file.writeText("broken")

        repository().resolve()
        assertTrue(bad.exists())
        repository().resolve()

        assertEquals(setOf("account-a"), accountIds())
    }

    @Test
    fun `nothing is deleted with a newer registry, an unreadable one or an entry without its account`() = runBlocking {
        signIn("account-a", "machine-a")
        file.parentFile!!.mkdirs()
        file.writeText("""{"version":2,"sources":[]}""")
        repository().resolve()
        assertEquals(setOf("account-a"), accountIds())

        file.delete()
        file.mkdirs() // cannot be read
        assertEquals(CurrentSource.Unknown, repository().resolve())
        assertEquals(setOf("account-a"), accountIds())

        file.delete()
        write(entry("p-1", "plex", "machineId" to "m"), entry(plex().id, "plex", "accountId" to "other"))
        val repo = repository()
        repo.resolve()
        repo.remove(plex().id)
        assertEquals(setOf("account-a"), accountIds())
    }

    @Test
    fun `removing the last source of an account deletes it, else only that server`() = runBlocking {
        signIn("account-a", "machine-a", "machine-b")
        signIn("pending", "machine-a")
        val repo = repository()
        repo.resolve()
        repo.choosePlex(plex())
        repo.choosePlex(plex(machine = "machine-b"))

        repo.remove(plex().id)
        assertEquals(setOf("account-a", "pending"), accountIds())
        val left = accounts.load().first { it.accountId == "account-a" }
        assertEquals(listOf("machine-b"), left.servers.map { it.machineId })
        assertEquals(AccountToken("token-account-a"), left.token)

        repo.remove(plex(machine = "machine-b").id)
        assertEquals("a sign-in not yet used is left alone", setOf("pending"), accountIds())
    }

    @Test
    fun `a removal cancelled after the commit still deletes the account`() = runBlocking {
        file.parentFile!!.mkdirs()
        file.writeText("broken") // set aside: no later start would clean up
        signIn("account-a", "machine-a")
        val repo = repository()
        repo.resolve()
        repo.choosePlex(plex())
        assertTrue(bad.exists())

        lateinit var removal: Job
        removal = launch(start = CoroutineStart.LAZY) { repo.remove(plex().id) { removal.cancel() } }
        removal.join()

        assertTrue(removal.isCancelled)
        assertTrue(saved().sources.isEmpty())
        assertEquals(emptySet<String>(), accountIds())
    }

    @Test
    fun `an account that could not be deleted does not fail the removal and goes at the next start`() = runBlocking {
        signIn("account-a", "machine-a")
        val repo = repository()
        repo.choosePlex(plex())
        failAccounts = true

        assertTrue(repo.remove(plex().id))
        assertEquals(setOf("account-a"), accountIds())

        failAccounts = false
        repository().resolve()
        assertEquals(emptySet<String>(), accountIds())
    }

    @Test
    fun `library names are saved for display, commas included, and listed`() = runBlocking {
        signIn("account-a", "machine-a")
        val names = listOf("Films, HD", "Shows \"new\"")
        val source = PlexSource("machine-a", "account-a", "Test server", setOf("1", "2"), names)
        repository().choosePlex(source)

        val next = repository()
        next.resolve()

        assertEquals(names, next.saved.value.single().plex!!.sectionNames)
        assertEquals("Test server", next.saved.value.single().plex!!.serverName)
        assertNull(next.saved.value.single().server)
        assertEquals(names, (next.source(source.id) as PlexSource).sectionNames)
        assertTrue(source.sameAccess(plex()))
    }

    @Test
    fun `an entry without names or with unreadable ones is still usable`() = runBlocking {
        val fields = arrayOf("machineId" to "machine-a", "accountId" to "account-a", "sections" to "1")
        for (extra in listOf(emptyArray(), arrayOf("sectionNames" to "not json"))) {
            write(entry(plex().id, SourceEntry.TYPE_PLEX, *fields, *extra))
            val repo = repository()
            repo.resolve()
            assertEquals(emptyList<String>(), repo.saved.value.single().plex!!.sectionNames)
        }
    }

    @Test
    fun `plex is never the default, a later folder is`() = runBlocking {
        val repo = repository()
        repo.choosePlex(plex())
        assertNull(saved().defaultId)
        assertEquals(plex().id, choices.map["default"])

        repo.choose(smb)

        assertEquals(sourceIdOf(smb), saved().defaultId)
    }

    @Test
    fun `plex is not copied to a new profile`() = runBlocking {
        val repo = repository()
        repo.choosePlex(plex())

        repo.saveChoiceFor("new")

        assertNull(choices.map["new"])
    }

    @Test
    fun `the guest does not start on plex but may choose it`() = runBlocking {
        val repo = repository()
        repo.choose(smb)
        repo.choosePlex(plex())
        guest = true
        assertEquals(sourceIdOf(smb), (repo.resolve() as CurrentSource.Known).source?.id)

        repo.use(plex().id)

        assertEquals(plex().id, (repo.resolve() as CurrentSource.Known).source?.id)
    }

    @Test
    fun `without a folder the guest starts on nothing, and a plex default is ignored`() = runBlocking {
        repository().choosePlex(plex())
        guest = true
        assertNull((repository().resolve() as CurrentSource.Known).source)

        guest = false
        choices.map.clear()
        JsonSourceStore(file).save(saved().copy(defaultId = plex().id))
        assertNull((repository().resolve() as CurrentSource.Known).source)
    }

    @Test
    fun `changing libraries from a profile on another source moves nobody`() = runBlocking {
        val repo = repository()
        repo.choosePlex(plex())
        repo.choose(smb)
        val before = saved()
        val changed = PlexSource("machine-a", "account-a", "Test server", setOf("3"), listOf("Cartoons"))

        val result = repo.setPlexLibraries(changed)

        assertEquals(changed.id, result?.id)
        assertEquals(sourceIdOf(smb), choices.map["default"])
        assertEquals(sourceIdOf(smb), (repo.current.value as CurrentSource.Known).source?.id)
        assertEquals(before.defaultId, saved().defaultId)
        assertEquals(before.sources.map { it.id }, saved().sources.map { it.id })
        assertEquals(before.sources.first().addedMs, saved().sources.first().addedMs)
        val read = repository().source(changed.id) as PlexSource
        assertEquals(setOf("3"), read.sections)
        assertEquals(listOf("Cartoons"), read.sectionNames)
    }

    @Test
    fun `changing the libraries of the source in use publishes it, and unchanged ones write nothing`() = runBlocking {
        val repo = repository()
        repo.choosePlex(plex())

        repo.setPlexLibraries(plex(sections = setOf("1")))
        assertEquals(setOf("1"), ((repo.current.value as CurrentSource.Known).source as PlexSource).sections)

        val text = file.readText()
        file.setLastModified(1_000)
        assertNull(repo.setPlexLibraries(plex(sections = setOf("1"), name = "Renamed")))
        assertEquals(text, file.readText())
        assertEquals(1_000L, file.lastModified())
    }

    @Test
    fun `the guest, a missing source and a failed write change no library`() = runBlocking {
        val repo = repository()
        repo.choosePlex(plex())
        val text = file.readText()

        guest = true
        assertNull(repo.setPlexLibraries(plex(sections = setOf("9"))))
        guest = false
        assertNull(repo.setPlexLibraries(plex(account = "account-b", sections = setOf("9"))))
        assertEquals(text, file.readText())

        File(file.path + ".tmp").mkdirs() // the write cannot be made
        assertTrue(runCatching { repo.setPlexLibraries(plex(sections = setOf("9"))) }.isFailure)
        assertEquals(text, file.readText())
        assertEquals(setOf("1", "2"), (repo.saved.value.single().plex!!).sections)
    }

    @Test
    fun `changing libraries never assigns plex to a profile without a source`() = runBlocking {
        repository().choosePlex(plex())
        choices.map.clear()
        val repo = repository()

        repo.setPlexLibraries(plex(sections = setOf("1")))

        assertTrue(choices.map.isEmpty())
        assertNull(saved().defaultId)
        assertNull((repo.current.value as CurrentSource.Known).source)
    }
}
