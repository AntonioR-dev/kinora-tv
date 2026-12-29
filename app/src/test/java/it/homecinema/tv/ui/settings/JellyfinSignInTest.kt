package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.jellyfin.JellyfinAccount
import it.homecinema.tv.data.jellyfin.JellyfinAccountStore
import it.homecinema.tv.data.jellyfin.JellyfinAddress
import it.homecinema.tv.data.jellyfin.JellyfinAuth
import it.homecinema.tv.data.jellyfin.JellyfinDiscovery
import it.homecinema.tv.data.jellyfin.JellyfinException
import it.homecinema.tv.data.jellyfin.JellyfinFound
import it.homecinema.tv.data.jellyfin.JellyfinHttp
import it.homecinema.tv.data.jellyfin.JellyfinRefused
import it.homecinema.tv.data.jellyfin.JellyfinSearch
import it.homecinema.tv.data.jellyfin.JellyfinSession
import it.homecinema.tv.data.jellyfin.JellyfinToken
import it.homecinema.tv.data.jellyfin.JellyfinView
import it.homecinema.tv.data.plex.FakeNet
import it.homecinema.tv.source.JellyfinAccountCleaner
import it.homecinema.tv.source.JellyfinSignInSaver
import it.homecinema.tv.source.JellyfinSource
import it.homecinema.tv.source.JsonSourceStore
import it.homecinema.tv.source.LegacyFolder
import it.homecinema.tv.source.LegacySmb
import it.homecinema.tv.source.SourceChoices
import it.homecinema.tv.source.SourceRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val SERVER = "secret-server-id"
private const val USER = "secret-user-id"
private const val USER_NAME = "Secret User"
private const val NAME = "Secret Server"
private const val CODE = "987654"
private const val TOKEN = "secret-token-qqq"
private const val HTTP = "http://192.168.7.7:8096"
private const val HTTPS = "https://192.168.7.7:8920"

/** All values are invented. No request leaves the machine. */
class JellyfinSignInTest {
    @get:Rule val folder = TemporaryFolder()

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    private var now = 0L
    private var approved = true
    private var user = USER
    private var userName = USER_NAME
    private var version = "12.4.0"
    private var views = """{"Items":[{"Id":"m","Name":"Films","CollectionType":"movies"},
        {"Id":"t","Name":"Shows","CollectionType":"tvshows"},
        {"Id":"x","Name":"Home videos"},{"Id":"y","Name":"Records","CollectionType":"music"}]}"""
    private var found = JellyfinSearch(emptyList(), emptyList())

    private val net = FakeNet(::reply)
    private val http = JellyfinHttp(fake = net)
    private val auth = JellyfinAuth(http, { "secret-device-id" }, { now })
    private val store by lazy { JellyfinAccountStore(File(folder.root, "jellyfin/accounts.json"), Box) }
    private val session by lazy { JellyfinSession(http, auth, store) { "Test TV" } }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val repo by lazy {
        SourceRepository(
            store = JsonSourceStore(File(folder.root, "sources.json")),
            legacy = object : LegacySmb {
                override suspend fun read(): LegacyFolder? = null
                override suspend fun clear() = Unit
            },
            choices = object : SourceChoices {
                private val chosen = HashMap<String, String>()
                override fun get(profileId: String) = chosen[profileId]
                override fun set(profileId: String, sourceId: String) {
                    chosen[profileId] = sourceId
                }
            },
            box = Box,
            isLegacy = { false },
            sweep = {},
            profile = { "profile" },
            isGuest = { false },
            accounts = emptyMap(),
        )
    }
    private val cleaner by lazy {
        JellyfinAccountCleaner(store, { session }, { auth.logout(it, "Test TV") }, scope)
    }

    private fun reply(request: Request): FakeNet.Reply = when (request.url.encodedPath) {
        "/System/Info/Public" -> FakeNet.Reply(200, """{"Id":"$SERVER","ServerName":"$NAME","Version":"$version"}""")
        "/QuickConnect/Initiate" -> FakeNet.Reply(200, """{"Code":"$CODE","Secret":"s","Authenticated":false}""")
        "/QuickConnect/Connect" -> FakeNet.Reply(200, """{"Authenticated":$approved}""")
        "/Users/AuthenticateWithQuickConnect" -> FakeNet.Reply(
            200, """{"AccessToken":"$TOKEN","ServerId":"$SERVER","User":{"Id":"$user","Name":"$userName"}}""",
        )
        "/Sessions/Logout" -> FakeNet.Reply(204)
        "/UserViews" -> FakeNet.Reply(200, views)
        else -> FakeNet.Reply(404)
    }

    private fun address(value: String) = JellyfinAddress.parse(value)!!

    private fun server(at: String = HTTP) = JellyfinFound(address(at), SERVER, NAME, version)

    private fun source(sections: Set<String> = setOf("m")) = JellyfinSource(SERVER, USER, NAME, sections)

    private fun flow(
        again: JellyfinSource? = null,
        saved: Set<String>? = null,
        wait: suspend (Long) -> Unit = { now += it },
    ) = JellyfinSignInFlow(
        http, auth, store, JellyfinSignInSaver(store, session, cleaner, repo),
        server = { from, path, query -> session.request(from, path, query) },
        discovery = { found },
        deviceName = { "Test TV" },
        background = scope,
        again = again,
        savedSections = { _, _ -> saved },
        clock = { now },
        wait = wait,
    )

    private fun paths() = net.requests.map { it.url.encodedPath }

    private fun loggedOut() = paths().count { it == "/Sessions/Logout" }

    private fun saveAccount(at: String, token: String? = "old-token") = runBlocking {
        store.save(
            JellyfinAccount(SERVER, USER, "old-device", token?.let(::JellyfinToken), listOf(address(at)), USER_NAME),
        )
    }

    private fun assertNoSecret(value: Any) {
        for (secret in listOf(SERVER, USER, USER_NAME, NAME, CODE, TOKEN, "192.168", "device-id", "example")) {
            assertFalse("leaks $secret", value.toString().contains(secret))
        }
    }

    private suspend fun JellyfinSignInFlow.signInTo(found: JellyfinFound) {
        pick(JellyfinServerRow(found.serverName, found.address, found, certificate = false))
        assertTrue(step.value is JellyfinStep.Confirm)
        signIn()
    }

    @Test fun searchPickSignInAndChooseTheLibraries() = runBlocking {
        found = JellyfinSearch(listOf(server()), emptyList())
        val flow = flow()
        flow.begin()
        val rows = (flow.step.value as JellyfinStep.Servers).rows
        flow.pick(rows.single())
        val confirm = flow.step.value
        assertNoSecret(confirm)
        flow.back()
        assertTrue(flow.step.value is JellyfinStep.Servers)
        flow.pick(rows.single())
        flow.signIn()

        val libraries = flow.step.value as JellyfinStep.Libraries
        assertEquals(listOf("m", "t"), libraries.choice.rows.map { it.key })
        assertEquals(listOf("Home videos"), libraries.mixed)
        assertEquals(setOf("m", "t"), libraries.choice.checked)
        assertNoSecret(libraries)
        flow.toggle("t")
        flow.confirmLibraries()
        val done = flow.step.value as JellyfinStep.Done
        assertEquals(setOf("m"), done.source.sections)
        assertEquals(listOf("Films"), done.source.sectionNames)
        assertEquals(USER_NAME, store.load().single().userName)
        assertNoSecret(done)
    }

    @Test fun theCodeCountsDownAndExpires() = runBlocking {
        approved = false
        val seen = mutableListOf<Int>()
        lateinit var flow: JellyfinSignInFlow
        flow = flow(wait = { ms ->
            (flow.step.value as JellyfinStep.Code).also { seen += flow.remainingS(it); assertNoSecret(it) }
            now += ms
        })
        flow.signInTo(server())

        assertEquals(JellyfinStep.Expired, flow.step.value)
        assertEquals(listOf(599, 594), seen.take(2))
        scope.coroutineContext.job.children.forEach { it.join() }
        assertEquals(599 / 5, paths().count { it == "/QuickConnect/Connect" })
        assertTrue("/Users/AuthenticateWithQuickConnect" in paths()) // the abandoning
        assertTrue(store.load().isEmpty())
    }

    @Test fun leavingWhileTheCodeWaitsAbandonsIt() = runBlocking {
        approved = false
        val flow = flow(wait = { awaitCancellation() })
        val job = launch(start = CoroutineStart.UNDISPATCHED) { flow.signInTo(server()) }
        while (flow.step.value !is JellyfinStep.Code) kotlinx.coroutines.yield()
        approved = true
        job.cancelAndJoin()
        scope.coroutineContext.job.children.forEach { it.join() }
        flow.discard()

        assertEquals(1, loggedOut())
        assertTrue(store.load().isEmpty())
    }

    @Test fun leavingAfterTheSignInLogsItOut() = runBlocking {
        val flow = flow()
        flow.signInTo(server())
        assertTrue(flow.step.value is JellyfinStep.Libraries)

        flow.discard()
        scope.coroutineContext.job.children.forEach { it.join() }

        assertTrue(store.load().isEmpty())
        assertEquals(1, loggedOut())
    }

    @Test fun aSavedSourceKeepsItsLibraries() = runBlocking {
        val flow = flow(saved = setOf("t", "gone"))
        flow.signInTo(server())
        assertEquals(setOf("t"), (flow.step.value as JellyfinStep.Libraries).choice.checked)
    }

    @Test fun noLibraryToReadIsSaid() = runBlocking {
        views = """{"Items":[{"Id":"x","Name":"Home videos"}]}"""
        val flow = flow()
        flow.signInTo(server())
        assertTrue(flow.step.value is JellyfinStep.NoLibraries)
        assertNoSecret(flow.step.value)
    }

    @Test fun aServerSavedOverHttpsIsNotSignedInToOverHttp() = runBlocking {
        saveAccount(HTTPS)
        found = JellyfinSearch(listOf(server()), emptyList())
        val flow = flow()
        flow.search()
        flow.signInTo(server())

        assertEquals(JellyfinStep.HttpsSaved, flow.step.value)
        assertFalse("/QuickConnect/Initiate" in paths())
        assertEquals(address(HTTPS), store.load().single().addresses.single())

        flow.typed("192.168.7.7") // a bare address is HTTP, and was not asked for as such
        flow.signIn()
        assertEquals(JellyfinStep.HttpsSaved, flow.step.value)

        flow.typed(HTTP)
        flow.signIn()
        assertTrue(flow.step.value is JellyfinStep.Libraries)
        assertEquals(address(HTTP), store.load().single().addresses.single())
    }

    @Test fun theSaverLogsOutASignInThatWouldMoveHttpsToHttp() = runBlocking {
        saveAccount(HTTPS)
        val saver = JellyfinSignInSaver(store, session, cleaner, repo)
        val new = JellyfinAccount(SERVER, USER, "new-device", JellyfinToken(TOKEN), listOf(address(HTTP)))

        val error = runCatching { saver.save(new) }.exceptionOrNull()

        assertEquals(JellyfinException.Kind.NOT_SECURE, (error as JellyfinException).kind)
        assertEquals(1, loggedOut())
        assertTrue(net.requests.last().header("Authorization")!!.contains(TOKEN))
        assertEquals("old-device", store.load().single().deviceId)

        saver.save(new, httpAsked = true)
        assertEquals("new-device", store.load().single().deviceId)
    }

    @Test fun signingInAgainAsSomeoneElseIsRefused() = runBlocking {
        saveAccount(HTTP, token = null)
        user = "someone-else"
        userName = "Other"
        val flow = flow(again = source())
        flow.begin()

        val wrong = flow.step.value as JellyfinStep.WrongUser
        assertEquals("Other", wrong.approvedBy)
        assertEquals(USER_NAME, wrong.expected)
        assertNoSecret(wrong)
        assertEquals(1, loggedOut())
    }

    @Test fun signingInAgainWithoutAnAccountStillWantsTheSameUser() = runBlocking {
        user = "someone-else"
        found = JellyfinSearch(listOf(server()), emptyList())
        val flow = flow(again = source())
        flow.begin() // no address: a search
        flow.signInTo(server())
        assertTrue(flow.step.value is JellyfinStep.WrongUser)

        user = USER
        flow.retry()
        assertTrue(flow.step.value is JellyfinStep.Done)
        flow.discard() // no saved source in this test: the account goes
    }

    @Test fun signingInAgainGoesStraightToTheCodeAtTheSavedAddress() = runBlocking {
        saveAccount(HTTPS, token = null)
        val flow = flow(again = source())
        flow.begin()

        assertEquals(source().id, (flow.step.value as JellyfinStep.Done).source.id)
        assertEquals("192.168.7.7", net.requests.first().url.host)
        assertEquals(8920, net.requests.first().url.port)
        assertFalse("/UserViews" in paths())
    }

    @Test fun anOldServerIsSaidBeforeAnythingElse() = runBlocking {
        version = "10.11.6"
        val flow = flow()
        flow.typed("192.168.7.7")
        assertTrue(flow.step.value is JellyfinStep.TooOld)
        assertNoSecret(flow.step.value)
        version = "12.0.0"
        flow.retry()
        assertTrue(flow.step.value is JellyfinStep.Confirm)
    }

    @Test fun aNameOutsideTheHomeNetworkIsRefused() = runBlocking {
        val flow = JellyfinSignInFlow(
            JellyfinHttp(resolver = { listOf(java.net.InetAddress.getByName("8.8.8.8")) }), auth, store,
            JellyfinSignInSaver(store, session, cleaner, repo),
            server = { from, path, query -> session.request(from, path, query) },
            discovery = { found }, deviceName = { "Test TV" }, background = scope,
        )
        flow.typed("http://media.example.com")
        assertEquals("media.example.com", (flow.step.value as JellyfinStep.NotHome).host)
        assertNoSecret(flow.step.value)
    }

    @Test fun aRefusedCertificateIsShown() = runBlocking {
        found = JellyfinSearch(
            emptyList(),
            listOf(JellyfinRefused(NAME, address(HTTPS), JellyfinException.Kind.CERTIFICATE, SERVER)),
        )
        val flow = flow()
        flow.search()
        val step = flow.step.value as JellyfinStep.Untrusted
        assertTrue(step.certificate)
        assertNoSecret(step)
    }

    @Test fun anotherServersCertificateIsNotSaidToBeTheSourcesOne() = runBlocking {
        saveAccount(HTTP)
        val other = JellyfinSearch(
            emptyList(),
            listOf(JellyfinRefused(NAME, address(HTTPS), JellyfinException.Kind.CERTIFICATE, "another-id")),
        )
        found = other
        val again = flow(again = source())
        again.search()
        assertEquals(JellyfinStep.NoServer, again.step.value)

        val moved = addressFlow(other)
        moved.search()
        assertEquals(JellyfinAddressStep.NotFound, moved.step.value)

        val adding = flow()
        adding.search()
        assertTrue(adding.step.value is JellyfinStep.Untrusted)
    }

    @Test fun theNewAddressNamesTheCandidateThatWasRefused() = runBlocking {
        saveAccount(HTTP)
        net.answer = {
            when (it.url.port) {
                8920 -> throw javax.net.ssl.SSLPeerUnverifiedException("x")
                443 -> throw java.io.IOException("refused")
                else -> FakeNet.Reply(404)
            }
        }
        val flow = addressFlow(found)
        flow.typed("nas.example")
        assertEquals(8920, (flow.step.value as JellyfinAddressStep.Untrusted).address.url.port)
    }

    @Test fun theLibraryEditorTellsOfAGoneLibrary() = runBlocking {
        saveAccount(HTTP)
        val editor = JellyfinLibraryEditor({ from, path, query -> session.request(from, path, query) }, source(setOf("m", "gone")))
        editor.load()
        val step = editor.step.value as JellyfinLibrariesStep.Choose
        assertTrue(step.gone)
        assertEquals(setOf("m"), editor.chosen()!!.sections)
        assertNoSecret(step)
    }

    @Test fun aSourceThatCouldNotBeSavedAsksForANewCode() = runBlocking {
        val flow = flow()
        flow.signInTo(server())
        flow.confirmLibraries()
        flow.discard() // as the saver does when the source cannot be chosen
        flow.retry()

        assertEquals(2, paths().count { it == "/QuickConnect/Initiate" })
        assertTrue(flow.step.value is JellyfinStep.Libraries)
    }

    @Test fun httpTypedForAServerSavedOverHttpsIsOfferedAsItsNewAddress() = runBlocking {
        saveAccount(HTTPS)
        val flow = addressFlow(JellyfinSearch(emptyList(), emptyList()))
        flow.typed("192.168.7.7")
        assertEquals(JellyfinAddressStep.HttpsSaved, flow.step.value)

        flow.typed(HTTP)
        assertTrue(flow.step.value is JellyfinAddressStep.Found)
    }

    @Test fun noStateNamesAnything() {
        val at = address(HTTP)
        val choice = PlexLibraryChoice(listOf(PlexLibraryRow(USER, NAME, true)), emptySet())
        listOf(
            JellyfinServerRow(NAME, at, server(), certificate = false),
            JellyfinStep.Servers(emptyList()), JellyfinStep.Confirm(server()), JellyfinStep.NotHome("media.example"),
            JellyfinStep.TooOld(NAME, "10.9"), JellyfinStep.Untrusted(at, true), JellyfinStep.Unreachable(NAME),
            JellyfinStep.Code(CODE, 0, NAME, at), JellyfinStep.Disabled(NAME), JellyfinStep.NotAllowed(NAME),
            JellyfinStep.WrongUser(USER_NAME, USER_NAME), JellyfinStep.Libraries(NAME, choice, listOf(NAME)),
            JellyfinStep.NoLibraries(NAME), JellyfinStep.Done(source()), JellyfinAddressStep.SameAddress(at),
            JellyfinAddressStep.NotHome("media.example"), JellyfinAddressStep.Untrusted(at, false),
            JellyfinLibrariesStep.Choose(choice, listOf(NAME), false), JellyfinLibraryList(emptyList(), listOf(NAME)),
        ).forEach(::assertNoSecret)
    }

    @Test fun onlyMovieAndShowLibrariesCanBePicked() {
        val list = jellyfinLibraries(
            listOf(
                JellyfinView("1", "movies", "A"), JellyfinView("2,3", "movies", "B"), JellyfinView(null, "tvshows", "C"),
                JellyfinView("4", "mixed", "D"), JellyfinView("5", "livetv", "E"), JellyfinView("6", null, "F"),
            ),
        )
        assertEquals(listOf("1"), list.rows.map { it.key })
        assertEquals(listOf("D", "F"), list.mixed)
    }

    private fun addressFlow(searched: JellyfinSearch) =
        JellyfinAddressFlow(session, { searched }, { store.load().single().addresses.single() }, source())

    @Test fun aNewAddressGetsTheSignInOnlyOnceAccepted() = runBlocking {
        saveAccount(HTTP)
        val new = JellyfinFound(address("http://192.168.7.8:8096"), SERVER, NAME, version)
        val flow = addressFlow(JellyfinSearch(listOf(new), emptyList()))
        flow.search()
        assertTrue(flow.step.value is JellyfinAddressStep.Found)
        assertNoSecret(flow.step.value)
        assertTrue(net.requests.none { it.header("Authorization").orEmpty().contains("old-token") })

        flow.confirm()
        assertEquals(JellyfinAddressStep.Done, flow.step.value)
        assertEquals(new.address, store.load().single().addresses.single())
        assertEquals(USER_NAME, store.load().single().userName)
    }

    @Test fun theSameAddressAndAnHttpAddressForHttpsAreNotOffered() = runBlocking {
        saveAccount(HTTPS)
        val same = addressFlow(JellyfinSearch(listOf(server(HTTPS)), emptyList()))
        same.search()
        assertTrue(same.step.value is JellyfinAddressStep.SameAddress)
        assertNoSecret(same.step.value)

        val plain = addressFlow(JellyfinSearch(listOf(server()), emptyList()))
        plain.search()
        assertEquals(JellyfinAddressStep.HttpsSaved, plain.step.value)
        assertEquals(address(HTTPS), store.load().single().addresses.single())
    }
}
