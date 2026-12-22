package it.homecinema.tv.source

import it.homecinema.tv.R
import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.smb.SignInAgainException
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.store.SourceStores
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The registry on a real folder, with the legacy DataStore, the preferences and the cipher faked. */
class SourceRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class FakeLegacy(var saved: LegacyFolder? = null) : LegacySmb {
        var failRead = false
        var failClear = false
        var reads = 0
        override suspend fun read(): LegacyFolder? {
            reads++
            if (failRead) throw IOException("unreadable")
            return saved
        }
        override suspend fun clear() {
            if (failClear) throw IOException("disk full")
            saved = null
        }
    }

    private class FakeChoices : SourceChoices {
        val map = HashMap<String, String>()
        override fun get(profileId: String) = map[profileId]
        override fun set(profileId: String, sourceId: String) {
            map[profileId] = sourceId
        }
    }

    private class FakeBox : SecretBox {
        var broken = false
        private var n = 0
        override fun encrypt(plain: String) = "enc${n++}:$plain"
        override fun decrypt(stored: String): String {
            if (broken) throw GeneralSecurityException("broken")
            return stored.substringAfter(':')
        }
    }

    private val legacy = FakeLegacy()
    private val choices = FakeChoices()
    private val box = FakeBox()
    private var profile = "default"
    private var guest = false
    private var failSave = false
    private var whileSaving: () -> Unit = {}

    private val file by lazy { JsonSourceStore.fileFor(folder.root) }
    private val bad by lazy { File(file.path + ".bad") }
    private val libraryDir by lazy { File(folder.root, "library") }

    /** A new process. */
    private fun repository(): SourceRepository {
        val real = JsonSourceStore(file)
        val stores = SourceStores(libraryDir)
        return SourceRepository(
            store = object : SourcesStore by real {
                override suspend fun save(file: SourcesFile) {
                    if (failSave) throw IOException("disk full")
                    whileSaving()
                    real.save(file)
                }
            },
            legacy = legacy,
            choices = choices,
            box = box,
            isLegacy = stores::isLegacy,
            sweep = stores::sweep,
            profile = { profile },
            isGuest = { guest },
            clock = { 42L },
        )
    }

    private fun server(name: String, password: String = "testpass") =
        SmbServer("TEST-PC", "Video", name, "testuser", "", password)

    private fun idOf(name: String) = sourceIdOf(server(name))

    private fun old(name: String, asGuest: Boolean = false) = LegacyFolder(
        "TEST-PC", "Video", name, if (asGuest) "" else "testuser", "",
        if (asGuest) null else "old:testpass", asGuest,
    )

    private fun saved(): SourcesFile = runBlocking { JsonSourceStore(file).load()!! }

    private val CurrentSource.server: SmbServer? get() = ((this as CurrentSource.Known).source as SmbSource?)?.server

    private fun orphan(id: String): File = File(libraryDir, "sources/$id").apply { mkdirs() }

    // ---- migration ----

    @Test
    fun `a saved login becomes one default source with the password untouched`() = runBlocking {
        legacy.saved = old("A")

        val now = repository().resolve()

        assertEquals("testpass", now.server!!.password)
        assertEquals("A", now.server!!.folder)
        val registry = saved()
        assertEquals(idOf("A"), registry.defaultId)
        val entry = registry.sources.single()
        assertEquals(idOf("A"), entry.id)
        assertEquals("smb", entry.type)
        assertEquals("old:testpass", entry.password)
        assertTrue(entry.legacyStore)
        assertEquals(42L, entry.addedMs)
        assertEquals("the DataStore stays", "A", legacy.saved!!.folder)
    }

    @Test
    fun `a guest login keeps no user and no password`() = runBlocking {
        legacy.saved = old("A", asGuest = true)

        assertTrue(repository().resolve().server!!.guest)

        val entry = saved().sources.single()
        assertNull(entry.password)
        assertFalse("username" in entry.fields)
    }

    @Test
    fun `with no server an empty registry is written and there is no source`() = runBlocking {
        assertNull(repository().resolve().server)

        assertEquals(SourcesFile(), saved())
    }

    @Test
    fun `legacyStore follows legacy-owner and not the DataStore`() = runBlocking {
        legacy.saved = old("B")
        libraryDir.mkdirs()
        File(libraryDir, "legacy-owner").writeText(idOf("A"))

        repository().resolve()

        assertFalse(saved().sources.single().legacyStore)
    }

    @Test
    fun `a read failure writes nothing and is retried`() = runBlocking {
        legacy.saved = old("A")
        legacy.failRead = true
        val repo = repository()

        assertEquals(CurrentSource.Unknown, repo.resolve())
        assertFalse(file.exists())

        legacy.failRead = false
        assertEquals("A", repo.resolve().server!!.folder)
    }

    @Test
    fun `choosing while the state is unknown fails and writes nothing`() = runBlocking {
        legacy.failRead = true
        val repo = repository()

        try {
            repo.choose(server("B"))
            fail("should have thrown")
        } catch (_: IOException) {
        }

        assertFalse(file.exists())
        assertTrue(choices.map.isEmpty())
    }

    @Test
    fun `a crash before the commit migrates again`() = runBlocking {
        legacy.saved = old("A")
        failSave = true
        assertEquals("A", repository().resolve().server!!.folder)
        assertFalse(file.exists())
        // What a process killed during the write leaves behind.
        file.parentFile!!.mkdirs()
        File(file.path + ".tmp").writeText("{\"version\":1,\"sour")
        failSave = false

        assertEquals("A", repository().resolve().server!!.folder)
        assertEquals(idOf("A"), saved().defaultId)
    }

    @Test
    fun `a migrated registry that cannot be written is used and written at a later call`() = runBlocking {
        legacy.saved = old("A")
        failSave = true
        val other = orphan(idOf("C"))
        val repo = repository()
        assertEquals("A", repo.resolve().server!!.folder)
        legacy.failRead = true // it is not read again

        try {
            repo.remove(idOf("A"))
            fail("should have thrown")
        } catch (_: IOException) {
        }
        assertEquals("A", repo.resolve().server!!.folder)
        assertFalse(file.exists())
        assertEquals("A", legacy.saved!!.folder)
        assertTrue(other.isDirectory)

        failSave = false
        repo.resolve()

        assertEquals(idOf("A"), saved().defaultId)
    }

    @Test
    fun `choosing over a registry that is still unwritten writes both`() = runBlocking {
        legacy.saved = old("A")
        failSave = true
        val repo = repository()
        repo.resolve()
        failSave = false

        repo.choose(server("B"))

        assertEquals(idOf("A"), saved().defaultId)
        assertEquals(2, saved().sources.size)
    }

    @Test
    fun `after the commit the DataStore is not used to build the registry again`() = runBlocking {
        legacy.saved = old("A")
        repository().resolve()
        legacy.failRead = true

        assertEquals("A", repository().resolve().server!!.folder)
    }

    @Test
    fun `a broken registry is rebuilt from the DataStore and nothing is swept, now or later`() = runBlocking {
        legacy.saved = old("A")
        file.parentFile!!.mkdirs()
        file.writeText("{\"password\":\"old:testpass\", broken")
        val lost = orphan(idOf("B"))

        assertEquals("A", repository().resolve().server!!.folder)
        assertTrue(bad.isFile)
        assertEquals("no copy of the passwords", 0L, bad.length())
        repository().resolve()

        assertTrue(lost.isDirectory)
    }

    @Test
    fun `a registry of a newer version is left byte for byte`() = runBlocking {
        legacy.saved = old("A")
        file.parentFile!!.mkdirs()
        // Not even the shape this version knows.
        file.writeText("{\"version\":2, \"sources\":{\"password\":\"new\"}}\n")
        val before = file.readBytes()
        val other = orphan(idOf("C"))
        libraryDir.mkdirs()
        val top = File(libraryDir, "library.json").apply { writeText("{}") }
        File(libraryDir, "legacy-owner").writeText(idOf("C"))
        val repo = repository()

        assertEquals("A", repo.resolve().server!!.folder)
        try {
            repo.choose(server("B"))
            fail("should have thrown")
        } catch (_: NewerRegistryException) {
        }
        try {
            repo.remove(idOf("A"))
            fail("should have thrown")
        } catch (_: NewerRegistryException) {
        }
        repo.saveChoiceFor("p1")
        repository().resolve()

        assertArrayEquals(before, file.readBytes())
        assertFalse(bad.exists())
        assertFalse(File(file.path + ".tmp").exists())
        assertEquals("A", legacy.saved!!.folder)
        assertTrue(choices.map.isEmpty())
        assertTrue(other.isDirectory)
        assertTrue(top.isFile)
    }

    @Test
    fun `with a newer registry and an unreadable DataStore the state is unknown`() = runBlocking {
        file.parentFile!!.mkdirs()
        file.writeText("{\"version\":2}")
        legacy.failRead = true

        assertEquals(CurrentSource.Unknown, repository().resolve())

        assertEquals("{\"version\":2}", file.readText())
    }

    @Test
    fun `a registry that is JSON but not understood is kept without its passwords`() = runBlocking {
        file.parentFile!!.mkdirs()
        // No id: it cannot be decoded.
        file.writeText("{\"version\":1,\"sources\":[{\"type\":\"smb\",\"password\":\"old:testpass\"}]}")

        repository().resolve()

        assertEquals("{\"version\":1,\"sources\":[{\"type\":\"smb\"}]}", bad.readText())
    }

    @Test
    fun `a registry that cannot be read is not set aside`() = runBlocking {
        legacy.saved = old("A")
        file.mkdirs() // reading it fails with an I/O error

        assertEquals(CurrentSource.Unknown, repository().resolve())

        assertTrue(file.isDirectory)
        assertFalse(bad.exists())
    }

    @Test
    fun `an unreadable password is reported as a sign-in failure`() {
        assertEquals(R.string.error_login, smbErrorMessage(SignInAgainException()))
    }

    @Test
    fun `an undecryptable password keeps the entry and asks to sign in again`() = runBlocking {
        legacy.saved = old("A")
        box.broken = true

        val now = repository().resolve()

        assertTrue(now.server!!.needsSignIn)
        assertEquals("old:testpass", saved().sources.single().password)
    }

    @Test
    fun `adding a source carries the other passwords through untouched`() = runBlocking {
        legacy.saved = old("A")
        box.broken = true

        repository().choose(server("B"))

        assertEquals("old:testpass", saved().sources.first { it.id == idOf("A") }.password)
    }

    // ---- choices ----

    @Test
    fun `choosing keeps the default and the other profiles where they are`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        profile = "p1"
        repo.choose(server("B"))

        assertEquals("B", repo.resolve().server!!.folder)
        assertEquals(idOf("A"), saved().defaultId)
        profile = "p2"
        assertEquals("A", repo.resolve().server!!.folder)
        profile = "p1"
        assertEquals("B", repository().resolve().server!!.folder)
    }

    @Test
    fun `the first source ever chosen is the default`() = runBlocking {
        val repo = repository()

        repo.choose(server("A"))

        assertEquals(idOf("A"), saved().defaultId)
        profile = "p2"
        assertEquals("A", repo.resolve().server!!.folder)
    }

    @Test
    fun `a new login to the same folder replaces the entry`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        repo.resolve()

        repo.choose(server("A", password = "other"))

        val entry = saved().sources.single()
        assertEquals("enc0:other", entry.password)
        assertTrue(entry.legacyStore)
        assertEquals(42L, entry.addedMs)
        assertEquals("other", repo.resolve().server!!.password)
    }

    @Test
    fun `a new profile keeps the source in use`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        repo.saveChoiceFor("p1")
        assertEquals(idOf("A"), choices.map["p1"])
        profile = "p1"
        repo.choose(server("B"))

        repo.saveChoiceFor("p2")

        assertEquals(idOf("B"), choices.map["p2"])
    }

    @Test
    fun `a new profile saves nothing when there is no source`() = runBlocking {
        repository().saveChoiceFor("p1")

        assertTrue(choices.map.isEmpty())
    }

    // ---- guest ----

    @Test
    fun `the guest starts on the last profile's source and its choice lasts for the session`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        profile = "p1"
        repo.choose(server("B"))
        guest = true
        assertEquals("B", repo.resolve().server!!.folder)

        repo.choose(server("C"))

        assertEquals("C", repo.resolve().server!!.folder)
        assertEquals(mapOf("p1" to idOf("B")), choices.map)
        assertEquals(idOf("A"), saved().defaultId)
        assertEquals(3, saved().sources.size)
        repo.resetSession()
        assertEquals("B", repo.resolve().server!!.folder)
    }

    @Test
    fun `the guest changes no saved login and sets no default`() = runBlocking {
        val repo = repository()
        repo.choose(server("A"))
        val before = saved()
        guest = true

        repo.choose(server("A", password = "guests"))

        assertEquals(before, saved())
        assertEquals("guests", repo.resolve().server!!.password)
    }

    @Test
    fun `a folder added by the guest carries only the login the guest typed`() = runBlocking {
        val repo = repository()
        repo.choose(server("A", password = "owners"))
        guest = true

        repo.choose(server("B", password = "guests"))

        val added = saved().sources.single { it.id == idOf("B") }
        assertTrue(added.password!!.endsWith(":guests"))
    }

    @Test
    fun `a source added by the guest to an empty registry is nobody else's default`() = runBlocking {
        guest = true
        val repo = repository()
        repo.choose(server("A"))

        assertNull(saved().defaultId)
        repo.resetSession()
        assertNull(repo.resolve().server)
    }

    @Test
    fun `the guest cannot remove a source`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        repo.resolve()
        guest = true

        assertFalse(repo.remove(idOf("A")) { fail("nothing was removed") })

        assertEquals(1, saved().sources.size)
    }

    // ---- the source list ----

    @Test
    fun `the list holds every source, without passwords, also the guest's`() = runBlocking {
        val repo = repository()
        repo.choose(server("A"))
        guest = true
        repo.choose(server("B"))

        assertEquals(listOf(idOf("A"), idOf("B")), repo.saved.value.map { it.id })
        assertTrue(repo.saved.value.all { it.server!!.password.isEmpty() })
        assertEquals("testpass", (repo.source(idOf("A")) as SmbSource).server.password)

        guest = false
        repo.resetSession()
        repo.remove(idOf("B"))
        assertEquals(listOf(idOf("A")), repository().also { it.resolve() }.saved.value.map { it.id })
    }

    @Test
    fun `using a saved source changes only the choice of the profile in use`() = runBlocking {
        val repo = repository()
        repo.choose(server("A"))
        repo.choose(server("B"))
        profile = "p1"

        repo.use(idOf("A"))

        assertEquals("A", repo.resolve().server!!.folder)
        assertEquals(idOf("A"), choices.map["p1"])
        assertEquals(idOf("B"), choices.map["default"])
        assertNull(repo.use("unknown"))
        assertEquals("A", repo.resolve().server!!.folder)
        assertEquals(listOf("p1", "p2"), repo.usersOf(idOf("A"), listOf("default", "p1", "p2")))
    }

    @Test
    fun `what the guest uses lasts for the session`() = runBlocking {
        val repo = repository()
        repo.choose(server("A"))
        repo.choose(server("B"))
        guest = true

        repo.use(idOf("A"))

        assertEquals("A", repo.resolve().server!!.folder)
        assertEquals(mapOf("default" to idOf("B")), choices.map)
        repo.resetSession()
        assertEquals("B", repo.resolve().server!!.folder)
    }

    // ---- removal and sweep ----

    @Test
    fun `removing the last source survives a restart`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        repo.resolve()
        var told = 0

        assertTrue(repo.remove(idOf("A")) { told++ })

        assertEquals(1, told)
        assertNull(legacy.saved)
        assertEquals(SourcesFile(), saved())
        assertNull(repository().resolve().server)
    }

    @Test
    fun `a choice of a removed source gives no source, not the default`() = runBlocking {
        val repo = repository()
        repo.choose(server("A"))
        profile = "p1"
        repo.choose(server("B"))

        repo.remove(idOf("B"))

        assertNull(repo.resolve().server)
        profile = "p2"
        assertEquals("A", repo.resolve().server!!.folder)
    }

    @Test
    fun `removing another source leaves the DataStore`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        repo.choose(server("B"))

        repo.remove(idOf("B"))

        assertEquals("A", legacy.saved!!.folder)
    }

    @Test
    fun `a DataStore that could not be cleared is cleared at the next start`() = runBlocking {
        legacy.saved = old("A")
        legacy.failClear = true
        val repo = repository()
        repo.resolve()
        assertTrue(repo.remove(idOf("A")))
        legacy.failClear = false

        repository().resolve()

        assertNull(legacy.saved)
    }

    @Test
    fun `folders of unknown sources are swept when the registry is read cleanly`() = runBlocking {
        val repo = repository()
        repo.choose(server("A"))
        repo.choose(server("B"))
        val kept = orphan(idOf("B"))
        val gone = orphan(idOf("C"))
        repo.resolve()
        assertTrue("only at startup", gone.isDirectory)

        repository().resolve()

        assertTrue(kept.isDirectory)
        assertFalse(gone.exists())
    }

    @Test
    fun `nothing is swept by the start that builds the registry`() = runBlocking {
        val other = orphan(idOf("C"))

        repository().resolve()

        assertTrue(other.isDirectory)
    }

    // ---- after a wait ----

    @Test
    fun `a chosen source is not still in use after a switch of profile`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        profile = "p1"
        val chosen = repo.choose(server("B"))
        assertTrue(repo.stillInUse(chosen))

        profile = "p2"

        assertFalse(repo.stillInUse(chosen))
    }

    @Test
    fun `a chosen source is not still in use once removed`() = runBlocking {
        val repo = repository()
        val chosen = repo.choose(server("A"))

        repo.remove(chosen.id)

        assertFalse(repo.stillInUse(chosen))
    }

    @Test
    fun `the guest's source is not still in use after its session`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        guest = true
        val chosen = repo.choose(server("B"))
        assertTrue(repo.stillInUse(chosen))

        repo.resetSession()

        assertFalse(repo.stillInUse(chosen))
    }

    @Test
    fun `a switch during the write saves the choice for the profile that asked`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        profile = "p1"
        repo.resolve()
        whileSaving = { profile = "p2" }

        val chosen = repo.choose(server("B"))

        assertEquals(mapOf("p1" to idOf("B")), choices.map)
        assertEquals("A", (repo.current.value).server!!.folder)
        assertFalse(repo.stillInUse(chosen))
    }

    @Test
    fun `a guest leaving during the write changes no profile's choice`() = runBlocking {
        legacy.saved = old("A")
        val repo = repository()
        repo.resolve()
        guest = true
        whileSaving = { guest = false }

        val chosen = repo.choose(server("B"))

        assertTrue(choices.map.isEmpty())
        assertEquals("A", repo.current.value.server!!.folder)
        assertFalse(repo.stillInUse(chosen))
    }

    // ---- switch of profile ----

    @Test
    fun `a switch activates a different source once, else rematches for a new language`() {
        val a = SmbSource(server("A"))
        val b = SmbSource(server("B"))
        fun now(source: LibrarySource?) = CurrentSource.Known(source)

        assertEquals(SwitchAction.Activate(b), switchAction(true, a, now(b), metadataChanged = true))
        assertEquals(SwitchAction.None, switchAction(true, a, now(SmbSource(server("A"))), metadataChanged = false))
        assertEquals(SwitchAction.Rematch, switchAction(true, a, now(SmbSource(server("A"))), metadataChanged = true))
        assertEquals(SwitchAction.Activate(null), switchAction(true, a, now(null), metadataChanged = false))
        assertEquals(SwitchAction.Rematch, switchAction(true, a, CurrentSource.Unknown, metadataChanged = true))
        assertEquals(SwitchAction.None, switchAction(false, null, now(a), metadataChanged = true))
    }
}
