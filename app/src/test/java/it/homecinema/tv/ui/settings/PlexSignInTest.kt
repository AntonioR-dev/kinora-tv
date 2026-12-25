package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.plex.ACCOUNT
import it.homecinema.tv.data.plex.ADDRESS
import it.homecinema.tv.data.plex.AccountToken
import it.homecinema.tv.data.plex.CODE
import it.homecinema.tv.data.plex.FakeNet
import it.homecinema.tv.data.plex.MACHINE
import it.homecinema.tv.data.plex.PlexAccount
import it.homecinema.tv.data.plex.PlexAccountStore
import it.homecinema.tv.data.plex.PlexAuth
import it.homecinema.tv.data.plex.PlexHttp
import it.homecinema.tv.data.plex.PlexSession
import it.homecinema.tv.data.plex.SERVER_TOKEN
import it.homecinema.tv.data.plex.SavedServer
import it.homecinema.tv.data.plex.ServerToken
import it.homecinema.tv.data.plex.TOKEN
import it.homecinema.tv.data.plex.assertNoSecret
import it.homecinema.tv.data.plex.connection
import it.homecinema.tv.data.plex.identity
import it.homecinema.tv.data.plex.offline
import it.homecinema.tv.data.plex.resources
import it.homecinema.tv.source.JsonSourceStore
import it.homecinema.tv.source.LegacyFolder
import it.homecinema.tv.source.LegacySmb
import it.homecinema.tv.source.PlexAccounts
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.SourceChoices
import it.homecinema.tv.source.SourceRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Signing in to Plex and saving the result, with a fake network and clock. All values are invented. */
class PlexSignInTest {
    @get:Rule val folder = TemporaryFolder()

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    private var now = 0L
    private var claimAfterPolls = 2
    private var polls = 0
    private var pinsMade = 0
    private var cloudDown = false
    private var resourcesStatus = 200
    private var listed = resources(connection(ADDRESS))
    private var serverDown = false
    private var sections =
        """{"MediaContainer":{"Directory":[
        {"key":"1","type":"movie","title":"Films"},{"key":"2","type":"show","title":"Series"},
        {"key":"3","type":"artist","title":"Music"}]}}"""
    private var rateLimitedOnce = false

    private val net = FakeNet { answer(it) }
    private val http = PlexHttp(fake = net)
    private val auth = PlexAuth(http, newClientId = { "secret-client-id" }, clock = { now })

    private fun answer(request: Request): FakeNet.Reply {
        val path = request.url.encodedPath
        if (request.url.host != "clients.plex.tv") {
            return when {
                serverDown -> offline()
                path == "/identity" -> FakeNet.Reply(200, identity())
                else -> FakeNet.Reply(200, sections)
            }
        }
        if (cloudDown) offline()
        return when (path) {
            "/api/v2/pins" -> {
                pinsMade++
                FakeNet.Reply(201, """{"id":7,"code":"$CODE","expiresIn":30}""")
            }
            "/api/v2/pins/7" -> {
                polls++
                when {
                    rateLimitedOnce && polls == 1 -> FakeNet.Reply(429, headers = mapOf("Retry-After" to "4"))
                    polls >= claimAfterPolls -> FakeNet.Reply(200, """{"authToken":"$TOKEN"}""")
                    else -> FakeNet.Reply(200, "{}")
                }
            }
            "/api/v2/user" -> FakeNet.Reply(200, """{"uuid":"$ACCOUNT"}""")
            else -> FakeNet.Reply(resourcesStatus, listed)
        }
    }

    private val waits = ArrayList<Long>()

    private fun flow(again: PlexSource? = null) = PlexSignInFlow(http, auth, again, clock = { now }) {
        waits += it
        now += it
    }

    private suspend fun signedIn(flow: PlexSignInFlow = flow()): PlexSignedIn {
        flow.run()
        flow.pick(MACHINE)
        flow.confirmLibraries()
        return (flow.step.value as PlexStep.Done).result
    }

    @Test fun aCodeTypedLeadsToTheServersAndTheirVideoLibrariesAllChecked() = runBlocking {
        val flow = flow()
        flow.run()
        val rows = (flow.step.value as PlexStep.Servers).rows
        assertEquals(listOf(MACHINE), rows.map { it.machineId })
        assertTrue(rows.single().reachable)
        assertNoSecret(flow.step.value)
        assertNoSecret(rows)

        flow.pick(MACHINE)

        val libraries = flow.step.value as PlexStep.Libraries
        assertEquals(listOf("1", "2"), libraries.choice.rows.map { it.key })
        assertEquals(setOf("1", "2"), libraries.choice.checked)
        assertNoSecret(libraries)
        assertNoSecret(libraries.choice.rows)
        flow.confirmLibraries()

        val result = (flow.step.value as PlexStep.Done).result
        assertEquals(setOf("1", "2"), result.source.sections)
        assertEquals(listOf("Films", "Series"), result.source.sectionNames)
        assertEquals(ACCOUNT, result.accountId)
        assertNoSecret(flow.step.value)
        assertNoSecret(result)
    }

    @Test fun onlyTheCheckedLibrariesAreTakenAndNoneDoesNotProceed() = runBlocking {
        val flow = flow()
        flow.run()
        flow.pick(MACHINE)

        flow.toggle("1")
        flow.toggle("2")
        assertTrue(!(flow.step.value as PlexStep.Libraries).choice.canContinue)
        flow.confirmLibraries()
        assertTrue(flow.step.value is PlexStep.Libraries)

        flow.toggle("2")
        flow.confirmLibraries()

        val source = (flow.step.value as PlexStep.Done).result.source
        assertEquals(setOf("2"), source.sections)
        assertEquals(listOf("Series"), source.sectionNames)
    }

    @Test fun aSourceAlreadySavedKeepsItsLibrariesChecked() = runBlocking {
        suspend fun checkedWith(saved: Set<String>): Set<String> {
            polls = 0
            val flow = PlexSignInFlow(
                http, auth,
                savedSections = { machine, account -> saved.takeIf { machine == MACHINE && account == ACCOUNT } },
                clock = { now },
            ) { now += it }
            flow.run()
            flow.pick(MACHINE)
            return (flow.step.value as PlexStep.Libraries).choice.checked
        }

        assertEquals(setOf("2"), checkedWith(setOf("2", "9")))
        assertEquals(setOf("1", "2"), checkedWith(setOf("9")))
    }

    @Test fun anUntypedCodeExpires() = runBlocking {
        claimAfterPolls = Int.MAX_VALUE
        val flow = flow()

        flow.run()

        assertEquals(PlexStep.Expired, flow.step.value)
        assertEquals(30_000L, now)
    }

    @Test fun aRateLimitIsWaitedOut() = runBlocking {
        rateLimitedOnce = true

        flow().run()

        assertEquals(2, polls)
        assertEquals(5, waits.size) // one before the first question, four for the pause
    }

    @Test fun leavingStopsThePolling() = runBlocking {
        claimAfterPolls = Int.MAX_VALUE
        val flow = PlexSignInFlow(http, auth, clock = { now }) {
            if (polls == 2) awaitCancellation()
        }
        val job = launch { flow.run() }
        while (polls < 2) yield()
        assertTrue(flow.step.value is PlexStep.Code)
        assertNoSecret(flow.step.value)

        job.cancel()
        job.join()

        assertEquals(2, polls)
    }

    @Test fun noInternetIsSaidAsSuch() = runBlocking {
        cloudDown = true
        val flow = flow()

        flow.run()

        assertEquals(PlexStep.Offline, flow.step.value)
    }

    @Test fun aRetryDoesNotAskForTheCodeAgain() = runBlocking {
        resourcesStatus = 500
        val flow = flow()
        flow.run()
        assertEquals(PlexStep.Failed, flow.step.value)

        resourcesStatus = 200
        flow.run()

        assertTrue(flow.step.value is PlexStep.Servers)
        assertEquals(1, pinsMade)
    }

    @Test fun noServerNoAddressAndNoLibraryEachHaveTheirPage() = runBlocking {
        listed = "[]"
        val flow = flow()
        flow.run()
        assertEquals(PlexStep.NoServer, flow.step.value)

        listed = resources(connection(ADDRESS))
        serverDown = true
        flow.run()
        assertTrue(flow.step.value is PlexStep.Unreachable)
        assertNoSecret(flow.step.value)

        serverDown = false
        sections = """{"MediaContainer":{"Directory":[{"key":"3","type":"artist"}]}}"""
        flow.run()
        flow.pick(MACHINE)
        assertTrue(flow.step.value is PlexStep.NoLibraries)
    }

    @Test fun signingInAgainWithAnotherAccountChangesNothing() = runBlocking {
        val flow = flow(PlexSource(MACHINE, "another-account", "Secret Server", setOf("1")))

        flow.run()

        assertEquals(PlexStep.OtherAccount, flow.step.value)
    }

    @Test fun signingInAgainNeedsNoChoiceAndNoReachableServer() = runBlocking {
        serverDown = true
        val source = PlexSource(MACHINE, ACCOUNT, "Secret Server", setOf("1"))
        val flow = flow(source)

        flow.run()

        val result = (flow.step.value as PlexStep.Done).result
        assertEquals(source.id, result.source.id)
        assertNull(result.server.address)
        assertEquals(ServerToken(SERVER_TOKEN), result.server.token)
    }

    @Test fun plexIsNotAskedWhileTheScreenIsOutOfSight() = runBlocking {
        val visible = CompletableDeferred<Unit>()
        val flow = PlexSignInFlow(http, auth, clock = { now }, awaitVisible = { visible.await() }) { now += it }
        val job = launch { flow.run() }
        repeat(20) { yield() }
        while (pinsMade == 0 || flow.step.value !is PlexStep.Code) yield()
        assertEquals(0, polls)

        visible.complete(Unit)
        job.join()

        assertTrue(flow.step.value is PlexStep.Servers)
    }

    @Test fun aFailedWriteForAKnownAccountDropsOnlyTheNewServer() = runBlocking {
        accounts.save(PlexAccount(ACCOUNT, "old-client", AccountToken("old"), listOf(other())))
        val signed = signedIn()
        sources.resolve()
        registry.delete()
        File(registry, "blocked").mkdirs()

        assertTrue(runCatching { saver.add(signed) }.isFailure)

        assertEquals(listOf("other-machine"), accounts.load().single().servers.map { it.machineId })
    }

    @Test fun anUnreadableRegistryNeverDropsAServerAlreadyKept() = runBlocking {
        val kept = SavedServer(MACHINE, ServerToken("kept-token"), null)
        accounts.save(PlexAccount(ACCOUNT, "old-client", AccountToken("old"), listOf(kept)))
        val signed = signedIn()
        File(registry, "blocked").mkdirs() // cannot be read

        assertTrue(runCatching { saver.add(signed) }.isFailure)

        assertEquals(listOf(MACHINE), accounts.load().single().servers.map { it.machineId })
    }

    @Test fun aServerListedTwiceIsShownOnce() = runBlocking {
        val one = resources(connection(ADDRESS)).trim().removePrefix("[").substringBefore(",\n {\"name\":\"a player")
        listed = "[$one,$one]"
        val flow = flow()

        flow.run()

        assertEquals(1, (flow.step.value as PlexStep.Servers).rows.size)
    }

    // Saving

    private val choices = object : SourceChoices {
        val map = HashMap<String, String>()
        override fun get(profileId: String) = map[profileId]
        override fun set(profileId: String, sourceId: String) {
            map[profileId] = sourceId
        }
    }
    private val accounts by lazy { PlexAccountStore(PlexAccountStore.fileFor(folder.root), Box) }
    private val registry by lazy { JsonSourceStore.fileFor(folder.root) }
    private val sources by lazy {
        SourceRepository(
            store = JsonSourceStore(registry),
            legacy = object : LegacySmb {
                override suspend fun read(): LegacyFolder? = null
                override suspend fun clear() = Unit
            },
            choices = choices,
            box = Box,
            isLegacy = { false },
            sweep = {},
            profile = { "default" },
            isGuest = { false },
            plexAccounts = PlexAccounts.None,
        )
    }
    private val saver by lazy { PlexSignInSaver(accounts, PlexSession(http, auth, accounts), sources) }

    private fun other() = SavedServer("other-machine", ServerToken("other-token"), null)

    @Test fun addingSavesTheAccountAndChoosesTheSourceKeepingTheOtherServers() = runBlocking {
        accounts.save(PlexAccount(ACCOUNT, "old-client", AccountToken("old"), listOf(other())))
        val signed = signedIn()

        saver.add(signed)

        val account = accounts.load().single()
        assertEquals(AccountToken(TOKEN), account.token)
        assertEquals(setOf("other-machine", MACHINE), account.servers.map { it.machineId }.toSet())
        assertEquals(ServerToken("other-token"), account.servers.first { it.machineId == "other-machine" }.token)
        assertEquals(signed.source.id, choices.map["default"])
    }

    @Test fun aRegistryThatCannotBeWrittenLeavesNoNewAccount() = runBlocking {
        val signed = signedIn()
        sources.resolve()
        registry.delete()
        File(registry, "blocked").mkdirs()

        val error = runCatching { saver.add(signed) }.exceptionOrNull()

        assertTrue(error != null && error !is CancellationException)
        assertTrue(accounts.load().isEmpty())
    }

    @Test fun signingInAgainAddsNoSourceAndNoChoice() = runBlocking {
        val source = PlexSource(MACHINE, ACCOUNT, "Secret Server", setOf("1"))
        val flow = flow(source)
        flow.run()

        saver.renew((flow.step.value as PlexStep.Done).result)

        assertEquals(AccountToken(TOKEN), accounts.load().single().token)
        assertTrue(choices.map.isEmpty())
        assertTrue(sources.saved.value.isEmpty())
    }
}
