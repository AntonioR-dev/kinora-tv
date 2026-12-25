package it.homecinema.tv.data.plex

import it.homecinema.tv.data.SecretBox
import java.io.File
import java.security.GeneralSecurityException
import java.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlexAccountStoreTest {
    @get:Rule val folder = TemporaryFolder()

    /** Reversible and unreadable as plain text. */
    private class FakeBox : SecretBox {
        var broken: String? = null
        override fun encrypt(plain: String) = "enc:" + Base64.getEncoder().encodeToString(plain.toByteArray())
        override fun decrypt(stored: String): String {
            val plain = String(Base64.getDecoder().decode(stored.removePrefix("enc:")))
            if (broken == plain) throw GeneralSecurityException("broken")
            return plain
        }
    }

    private val box = FakeBox()
    private val file by lazy { PlexAccountStore.fileFor(folder.root) }
    private val bad by lazy { File(file.path + ".bad") }
    private fun store() = PlexAccountStore(file, box)

    private fun account(id: String = ACCOUNT, client: String = CLIENT, token: String? = TOKEN) = PlexAccount(
        id, client, token?.let(::AccountToken),
        listOf(SavedServer(MACHINE, ServerToken(SERVER_TOKEN), ADDRESS.toHttpUrl())),
    )

    @Test fun secretsAreEncryptedAndReadBack() = runTest {
        store().save(account())
        val text = file.readText()
        listOf(TOKEN, SERVER_TOKEN, HOST).forEach { assertFalse(text.contains(it)) }
        val read = store().load().single()
        assertEquals(CLIENT, read.clientId)
        assertEquals(AccountToken(TOKEN), read.token)
        assertEquals(ServerToken(SERVER_TOKEN), read.servers.single().token)
        assertEquals("$ADDRESS/", read.servers.single().address.toString())
        assertNoSecret(read)
        assertNoSecret(read.servers.single())
    }

    @Test fun cleanupLeavesANewerFileAsItIs() = runTest {
        file.parentFile!!.mkdirs()
        val text = """{"version":2,"accounts":[{"accountId":"$ACCOUNT"}]}"""
        file.writeText(text)
        for (cleanup in listOf<suspend () -> Unit>(
            { store().retain(emptySet()) },
            { store().removeServer(ACCOUNT, MACHINE) },
        )) {
            assertTrue(runCatching { cleanup() }.exceptionOrNull() is NewerPlexAccountsException)
            assertEquals(text, file.readText())
        }
        assertFalse(bad.exists())
    }

    @Test fun cleanupOfADamagedFileLeavesNoSecretBehind() = runTest {
        file.parentFile!!.mkdirs()
        for (cleanup in listOf<suspend () -> Unit>(
            { store().retain(setOf(ACCOUNT)) },
            { store().removeServer(ACCOUNT, MACHINE) },
        )) {
            file.writeText("{broken $TOKEN")
            cleanup()
            assertFalse(file.exists())
            assertEquals("", bad.readText())
        }
    }

    @Test fun twoAccountsCoexist() = runTest {
        val store = store()
        store.save(account())
        store.save(account("second", "second-client", "second-token"))
        assertEquals(listOf(CLIENT, "second-client"), store.load().map { it.clientId })
        store.remove(ACCOUNT)
        assertEquals(listOf("second"), store.load().map { it.accountId })
    }

    @Test fun signingInAgainReplacesTheAccount() = runTest {
        val store = store()
        store.save(account())
        store.save(account(client = "newer-client", token = "newer-token"))
        val read = store.load().single()
        assertEquals("newer-client", read.clientId)
        assertEquals(AccountToken("newer-token"), read.token)
    }

    @Test fun unreadableTokenSparesTheRestAndIsNotErased() = runTest {
        val store = store()
        store.save(account())
        store.save(account("second", "second-client", "second-token"))
        box.broken = TOKEN
        val read = store.load()
        assertNull(read[0].token)
        assertEquals(AccountToken("second-token"), read[1].token)
        store.save(read[0])
        box.broken = null
        assertEquals(AccountToken(TOKEN), store.load().single { it.accountId == ACCOUNT }.token)
    }

    @Test fun damagedFileIsDeletedAndNothingIsKept() = runTest {
        for (text in listOf("{$TOKEN", "[]", "", """{"version":1,"accounts":[{"token":"$TOKEN"}]}""")) {
            file.parentFile!!.mkdirs()
            file.writeText(text)
            assertTrue(store().load().isEmpty())
            assertFalse(file.exists())
            assertEquals("", bad.readText())
        }
        store().save(account())
        assertEquals(1, store().load().size)
    }

    @Test fun newerFileIsLeftAlone() = runTest {
        file.parentFile!!.mkdirs()
        val newer = """{"version":2,"accounts":{}}"""
        file.writeText(newer)
        for (action in listOf<suspend () -> Unit>({ store().load() }, { store().save(account()) })) {
            val error = runCatching { action() }.exceptionOrNull()
            assertTrue(error is NewerPlexAccountsException)
            assertNoSecret(error)
        }
        assertEquals(newer, file.readText())
        assertFalse(bad.exists())
    }

    private fun update(token: String? = "rotated", machine: String = MACHINE) =
        SavedServer(machine, token?.let(::ServerToken), null)

    @Test fun updateServerKeepsANewerSignIn() = runTest {
        val store = store()
        store.save(account())
        store.save(account(client = "newer-client", token = "newer-token"))
        store.updateServer(ACCOUNT, CLIENT, update())
        val read = store.load().single()
        assertEquals("newer-client", read.clientId)
        assertEquals(AccountToken("newer-token"), read.token)
        assertEquals(ServerToken(SERVER_TOKEN), read.servers.single().token)
    }

    @Test fun updateServerKeepsTheOtherServersUpdates() = runTest {
        val store = store()
        store.save(account())
        // Both callers hold what was loaded before either wrote.
        listOf(
            async { store.updateServer(ACCOUNT, CLIENT, update("first")) },
            async { store.updateServer(ACCOUNT, CLIENT, update("second", "other-machine")) },
        ).awaitAll()
        val read = store.load().single()
        assertEquals(AccountToken(TOKEN), read.token)
        assertEquals(
            mapOf(MACHINE to ServerToken("first"), "other-machine" to ServerToken("second")),
            read.servers.associate { it.machineId to it.token },
        )
        // What the update left out is kept.
        assertEquals("$ADDRESS/", read.servers.single { it.machineId == MACHINE }.address.toString())
    }

    @Test fun updateServerDoesNotRestoreARemovedAccount() = runTest {
        val store = store()
        store.save(account())
        store.save(account("second", "second-client", "second-token"))
        store.remove(ACCOUNT)
        store.updateServer(ACCOUNT, CLIENT, update())
        assertEquals(listOf("second"), store.load().map { it.accountId })
    }

    @Test fun removeAndUpdateLeaveANewerFileAlone() = runTest {
        file.parentFile!!.mkdirs()
        val newer = """{"version":2,"accounts":[]}"""
        file.writeText(newer)
        for (action in listOf<suspend () -> Unit>(
            { store().remove(ACCOUNT) },
            { store().updateServer(ACCOUNT, CLIENT, update()) },
        )) {
            assertTrue(runCatching { action() }.exceptionOrNull() is NewerPlexAccountsException)
        }
        assertEquals(newer, file.readText())
        assertFalse(bad.exists())
    }

    @Test fun missingFileIsNoAccount() = runTest { assertTrue(store().load().isEmpty()) }
}
