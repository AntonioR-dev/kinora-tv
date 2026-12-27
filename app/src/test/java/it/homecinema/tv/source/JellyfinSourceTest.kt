package it.homecinema.tv.source

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.jellyfin.JellyfinAccount
import it.homecinema.tv.data.jellyfin.JellyfinAccountKey
import it.homecinema.tv.data.jellyfin.JellyfinAccountStore
import it.homecinema.tv.data.jellyfin.JellyfinAddress
import it.homecinema.tv.data.jellyfin.JellyfinAuth
import it.homecinema.tv.data.jellyfin.JellyfinHttp
import it.homecinema.tv.data.jellyfin.JellyfinSession
import it.homecinema.tv.data.jellyfin.JellyfinToken
import it.homecinema.tv.data.plex.FakeNet
import it.homecinema.tv.library.store.SourceStores
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Jellyfin entries in the registry and the cleanup of their accounts, on a real folder. All values are invented. */
class JellyfinSourceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private object NoLegacy : LegacySmb {
        override suspend fun read(): LegacyFolder? = null
        override suspend fun clear() = Unit
    }

    private class Choices : SourceChoices {
        val map = HashMap<String, String>()
        override fun get(profileId: String) = map[profileId]
        override fun set(profileId: String, sourceId: String) {
            map[profileId] = sourceId
        }
    }

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    private val choices = Choices()
    private var guest = false
    private val file by lazy { JsonSourceStore.fileFor(folder.root) }
    private val accounts by lazy { JellyfinAccountStore(JellyfinAccountStore.fileFor(folder.root), Box) }
    private val loggedOut = CopyOnWriteArrayList<String>()
    private var answer = CompletableDeferred(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var cleaner: JellyfinAccountCleaner
    private lateinit var session: JellyfinSession

    @After
    fun stop() = scope.cancel()

    /** A new process. */
    private fun repository(): SourceRepository {
        val http = JellyfinHttp(fake = FakeNet())
        session = JellyfinSession(http, JellyfinAuth(http), accounts) { "Test TV" }
        cleaner = JellyfinAccountCleaner(accounts, { session }, { loggedOut += it.userId + "@" + it.serverId; answer.await() }, scope)
        val stores = SourceStores(File(folder.root, "library"))
        return SourceRepository(
            store = JsonSourceStore(file),
            legacy = NoLegacy,
            choices = choices,
            box = Box,
            isLegacy = stores::isLegacy,
            sweep = stores::sweep,
            profile = { "default" },
            isGuest = { guest },
            clock = { 42L },
            accounts = mapOf(ServerType.JELLYFIN to cleaner),
        )
    }

    private fun jellyfin(server: String = "server-a", user: String = "user-a", sections: Set<String> = setOf("2", "1")) =
        JellyfinSource(server, user, "Test server", sections)

    private fun signIn(server: String = "server-a", user: String = "user-a") = runBlocking {
        accounts.save(
            JellyfinAccount(
                server, user, "device-$server-$user", JellyfinToken("token"),
                listOf(JellyfinAddress.parse("http://192.168.7.7:8096")!!),
            ),
        )
    }

    private fun saved() = runBlocking { accounts.load().map { it.userId + "@" + it.serverId }.toSet() }

    private suspend fun told(server: String, user: String) =
        withTimeout(5_000) { cleaner.serverTold(JellyfinAccountKey(server, user)) }

    private val entry = """{"id":"j-8d25c1e9df84b82e","type":"jellyfin","fields":{"serverId":"server-a",""" +
        """"userId":"user-a","serverName":"Test server","sections":"1,2"},"legacyStore":false,"addedMs":42}"""

    @Test
    fun `the id and the saved entry are these exact texts`() = runBlocking {
        assertEquals("j-8d25c1e9df84b82e", jellyfin().id)
        assertEquals("JellyfinSource", jellyfin().toString())

        repository().chooseJellyfin(jellyfin())

        assertEquals("""{"version":1,"sources":[$entry]}""", file.readText())
        val read = repository().source("j-8d25c1e9df84b82e") as JellyfinSource
        assertEquals("server-a", read.serverId)
        assertEquals("user-a", read.userId)
        assertEquals("Test server", read.serverName)
        assertEquals(setOf("1", "2"), read.sections)
    }

    @Test
    fun `it is never the default, never copied to a profile and never the guest's start`() = runBlocking {
        val repo = repository()
        repo.chooseJellyfin(jellyfin())

        choices.map.clear()
        assertNull((repo.resolve() as CurrentSource.Known).source)
        choices.map["default"] = jellyfin().id
        repo.saveChoiceFor("p2")
        assertNull(choices.map["p2"])
        guest = true
        assertNull((repository().resolve() as CurrentSource.Known).source)
    }

    @Test
    fun `the guest cannot add, change or remove one`() = runBlocking {
        signIn()
        val repo = repository()
        repo.chooseJellyfin(jellyfin())
        guest = true

        assertTrue(runCatching { repo.chooseJellyfin(jellyfin(user = "user-b")) }.isFailure)
        assertNull(repo.setJellyfinLibraries(jellyfin(sections = setOf("3"))))
        assertEquals(false, repo.remove(jellyfin().id))
        assertEquals(setOf("user-a@server-a"), saved())
    }

    @Test
    fun `changing the libraries changes only them`() = runBlocking {
        val repo = repository()
        repo.chooseJellyfin(jellyfin())

        assertEquals(setOf("3"), repo.setJellyfinLibraries(jellyfin(sections = setOf("3")))?.sections)
        assertNull(repo.setJellyfinLibraries(jellyfin(sections = setOf("3"))))
        assertEquals(setOf("3"), (repository().source(jellyfin().id) as JellyfinSource).sections)
    }

    @Test
    fun `two users of one server, and one user id on two servers, are removed one by one`() = runBlocking {
        val sources = listOf("server-a" to "user-a", "server-a" to "user-b", "server-b" to "user-a")
        val repo = repository()
        for ((server, user) in sources) {
            signIn(server, user)
            repo.chooseJellyfin(jellyfin(server, user))
        }
        assertEquals(3, repo.saved.value.map { it.id }.toSet().size)

        repo.remove(jellyfin().id)

        assertEquals(setOf("user-b@server-a", "user-a@server-b"), saved())
        assertEquals(true, told("server-a", "user-a"))
        assertEquals(listOf("user-a@server-a"), loggedOut.toList())
    }

    @Test
    fun `removing does not wait for a server that does not answer`() = runBlocking {
        answer = CompletableDeferred()
        signIn()
        val repo = repository()
        repo.chooseJellyfin(jellyfin())

        assertTrue(withTimeout(5_000) { repo.remove(jellyfin().id) })
        assertTrue(saved().isEmpty())

        answer.complete(false)
        assertEquals(false, told("server-a", "user-a"))
    }

    @Test
    fun `an account left without a source is deleted and logged out at the next start`() = runBlocking {
        signIn()
        signIn(user = "user-b")
        repository().chooseJellyfin(jellyfin())

        repository().resolve()

        assertEquals(setOf("user-a@server-a"), saved())
        assertEquals(true, told("server-a", "user-b"))
        assertEquals(listOf("user-b@server-a"), loggedOut.toList())
    }

    @Test
    fun `nothing is cleaned after a registry was set aside`() = runBlocking {
        signIn()
        file.parentFile!!.mkdirs()
        file.writeText("not json")

        repository().resolve()
        repository().resolve()

        assertEquals(setOf("user-a@server-a"), saved())
    }

    @Test
    fun `nothing is cleaned while an entry does not say its account`() = runBlocking {
        signIn()
        file.parentFile!!.mkdirs()
        file.writeText("""{"version":1,"sources":[${entry.replace(""""userId":"user-a",""", "")}]}""")

        repository().resolve()

        assertEquals(setOf("user-a@server-a"), saved())
    }

    private fun account(user: String = "user-a") = JellyfinAccount(
        "server-a", user, "device-new", JellyfinToken("token"),
        listOf(JellyfinAddress.parse("http://192.168.7.7:8096")!!),
    )

    private fun saver(repo: SourceRepository) = JellyfinSignInSaver(accounts, session, cleaner, repo)

    @Test
    fun `a sign-in whose source cannot be chosen leaves no new account behind`() = runBlocking {
        val repo = repository()
        val saver = saver(repo)
        saver.save(account())
        guest = true

        assertTrue(runCatching { saver.choose(jellyfin()) }.isFailure)

        assertTrue(saved().isEmpty())
        assertEquals(true, told("server-a", "user-a"))
    }

    @Test
    fun `an account that was there before is kept when its source cannot be chosen`() = runBlocking {
        signIn()
        val repo = repository()
        val saver = saver(repo)
        saver.save(account())
        guest = true

        assertTrue(runCatching { saver.choose(jellyfin()) }.isFailure)

        assertEquals(setOf("user-a@server-a"), saved())
    }

    @Test
    fun `a sign-in given up is deleted, unless a saved source reads with it`() = runBlocking {
        val repo = repository()
        val given = saver(repo)
        given.save(account("user-b"))
        given.discard()
        assertTrue(saved().isEmpty())

        val used = saver(repo)
        used.save(account())
        used.choose(jellyfin())
        used.discard()

        assertEquals(setOf("user-a@server-a"), saved())
    }

    @Test
    fun `without an accounts file no session is asked for`() = runBlocking {
        JellyfinAccountCleaner(accounts, { error("built") }, { true }, scope).retain(emptySet())
    }

    @Test
    fun `an account id cannot be read two ways`() {
        assertNotEquals(jellyfinAccountId("a\",\"b", "c"), jellyfinAccountId("a", "b\",\"c"))
    }
}
