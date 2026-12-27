package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.SecretBox
import java.io.File
import java.security.GeneralSecurityException
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val SERVER = "server-id"
private const val USER = "user-id"
private const val TOKEN = "secret-token-qqq"
private const val HOME = "http://192.168.7.7:8096/"
private const val SECOND = "https://films.example/"

/** All values are invented. */
class JellyfinAccountStoreTest {
    @get:Rule val folder = TemporaryFolder()

    /** Reversible and unreadable as plain text. */
    private class FakeBox : SecretBox {
        var broken: String? = null
        var onEncrypt: () -> Unit = {}
        override fun encrypt(plain: String) =
            "enc:" + Base64.getEncoder().encodeToString(plain.toByteArray()).also { onEncrypt() }
        override fun decrypt(stored: String): String {
            val plain = String(Base64.getDecoder().decode(stored.removePrefix("enc:")))
            if (broken == plain) throw GeneralSecurityException("broken")
            return plain
        }
    }

    private val box = FakeBox()
    private val file by lazy { JellyfinAccountStore.fileFor(folder.root) }
    private val bad by lazy { File(file.path + ".bad") }
    private val store by lazy { JellyfinAccountStore(file, box) }

    private fun account(
        user: String = USER,
        device: String = "device-1",
        token: String? = TOKEN,
        addresses: List<String> = listOf(HOME),
    ) = JellyfinAccount(SERVER, user, device, token?.let(::JellyfinToken), addresses.map { JellyfinAddress.parse(it)!! })

    private fun JellyfinAccount.values() = addresses.map { it.value }

    @Test fun theUserNameIsSavedEncryptedAndAFileWithoutOneStillLoads() = runTest {
        store.save(account())
        assertEquals("", store.load().single().userName)
        val named = JellyfinAccount(
            SERVER, USER, "device-1", JellyfinToken(TOKEN), listOf(JellyfinAddress.parse(HOME)!!), "Invented Name",
        )
        store.save(named)
        assertFalse(file.readText().contains("Invented Name"))
        assertEquals("Invented Name", store.load().single().userName)
        store.save(account())
        assertEquals("Invented Name", store.load().single().userName)
    }

    @Test fun oneAddressIsSavedEncryptedAndReadBack() = runTest {
        assertNull(store.save(account()))
        val text = file.readText()
        assertFalse(text.contains(TOKEN) || text.contains("192.168"))
        val read = JellyfinAccountStore(file, box).load().single()
        assertEquals(SERVER, read.serverId)
        assertEquals(USER, read.userId)
        assertEquals("device-1", read.deviceId)
        assertEquals(JellyfinToken(TOKEN), read.token)
        assertEquals(listOf(HOME), read.values())
    }

    @Test fun twoUsersOfOneServerCoexist() = runTest {
        store.save(account())
        store.save(account("second"))
        assertEquals(listOf(USER, "second"), store.load().map { it.userId })
        store.remove(JellyfinAccountKey(SERVER, USER))
        assertEquals(listOf("second"), store.load().map { it.userId })
        store.retain(emptySet())
        assertTrue(store.load().isEmpty())
    }

    @Test fun aSignInWithAnotherDeviceGivesBackTheOldOneToLogOut() = runTest {
        store.save(account())
        assertNull(store.save(account(token = "renewed")))
        val old = store.save(account(device = "device-2", token = "newer"))!!
        assertEquals("device-1", old.deviceId)
        assertEquals(JellyfinToken("renewed"), old.token)
        assertEquals(JellyfinToken("newer"), store.load().single().token)
    }

    /** Cancels the caller while [change] is being written. */
    private fun cancelledDuring(change: suspend () -> Unit) = runBlocking {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        box.onEncrypt = {
            arrived.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val changing = async(Dispatchers.Default) { change() }
        assertTrue(arrived.await(10, TimeUnit.SECONDS))
        changing.cancel()
        release.countDown()
        changing.join()
        box.onEncrypt = {}
    }

    @Test fun replacedAccountReachesACancelledCaller() = runBlocking {
        store.save(account())
        var replaced: JellyfinAccount? = null
        cancelledDuring { replaced = store.save(account(device = "device-2", token = "newer")) }
        assertEquals("device-1", replaced?.deviceId)
        assertEquals("device-2", store.load().single().deviceId)
    }

    @Test fun removalAskedForIsMadeEvenIfCancelledWhileWaiting() = runBlocking {
        store.save(account())
        var removed = false
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        box.onEncrypt = {
            arrived.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val saving = async(Dispatchers.Default) { store.save(account("second")) }
        assertTrue(arrived.await(10, TimeUnit.SECONDS))
        // Waits for the lock the save holds.
        val removing = async(start = CoroutineStart.UNDISPATCHED) {
            store.remove(JellyfinAccountKey(SERVER, USER))
            removed = true
        }
        removing.cancel()
        release.countDown()
        saving.await()
        removing.join()
        assertTrue(removed)
        assertEquals(listOf("second"), store.load().map { it.userId })
    }

    @Test fun damagedFileIsDeletedEvenIfTheMarkerCannotBeWritten() = runTest {
        file.parentFile!!.mkdirs()
        bad.mkdirs()
        file.writeText("{$TOKEN")
        val tmp = File(file.path + ".tmp").apply { writeText(TOKEN) }
        assertTrue(store.load().isEmpty())
        assertFalse(file.exists() || tmp.exists())
    }

    @Test fun whatIsLeftOutIsKeptForTheSameDeviceOnly() = runTest {
        store.save(account())
        store.save(account(token = null, addresses = emptyList()))
        assertEquals(JellyfinToken(TOKEN), store.load().single().token)
        assertEquals(listOf(HOME), store.load().single().values())
        store.save(account(device = "device-2", token = null, addresses = emptyList()))
        assertNull(store.load().single().token)
        assertTrue(store.load().single().addresses.isEmpty())
    }

    @Test fun unreadableValuesSpareTheRestAndAreNotErased() = runTest {
        store.save(account(addresses = listOf(HOME, SECOND)))
        store.save(account("second", token = "second-token"))
        box.broken = TOKEN
        assertNull(store.load()[0].token)
        assertEquals(JellyfinToken("second-token"), store.load()[1].token)
        store.save(store.load()[0])
        box.broken = HOME
        val partly = store.load().single { it.userId == USER }
        assertEquals(listOf(SECOND), partly.values())
        store.save(partly)
        box.broken = null
        val whole = store.load().single { it.userId == USER }
        assertEquals(JellyfinToken(TOKEN), whole.token)
        assertEquals(listOf(HOME, SECOND), whole.values())
    }

    @Test fun damagedFileIsDeletedAndNothingIsKept() = runTest {
        for (text in listOf("{$TOKEN", "[]", "", """{"version":1,"accounts":[{"token":"$TOKEN"}]}""")) {
            file.parentFile!!.mkdirs()
            file.writeText(text)
            assertTrue(store.load().isEmpty())
            assertFalse(file.exists())
            assertEquals("", bad.readText())
        }
        store.save(account())
        assertEquals(1, store.load().size)
    }

    @Test fun newerFileIsLeftAlone() = runTest {
        file.parentFile!!.mkdirs()
        val newer = """{"version":2,"accounts":{}}"""
        file.writeText(newer)
        for (action in listOf<suspend () -> Unit>(
            { store.load() },
            { store.save(account()) },
            { store.remove(JellyfinAccountKey(SERVER, USER)) },
            { store.retain(emptySet()) },
        )) {
            assertTrue(runCatching { action() }.exceptionOrNull() is NewerJellyfinAccountsException)
        }
        assertEquals(newer, file.readText())
        assertFalse(bad.exists())
    }

    @Test fun missingFileIsNoAccount() = runTest { assertTrue(store.load().isEmpty()) }
}
