package it.homecinema.tv.update

import it.homecinema.tv.library.tmdb.HttpResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateCheckerTest {
    private class Store(
        override var automatic: Boolean = true,
        override var lastAttemptMs: Long = 0,
        override var retryAfterMs: Long = 0,
        override var latestTag: String? = null,
    ) : UpdateStore

    private val store = Store()
    private var now = 1_000_000_000L
    private var requests = 0
    private var answer = CompletableDeferred<HttpResult>()

    private fun TestScope.checker(installed: String = "0.11.0-beta") = UpdateChecker(
        UpdateClient { _, _ -> requests++; answer.await() },
        store,
        installed,
        { now },
        TestScope(UnconfinedTestDispatcher(testScheduler)),
    )

    private fun answer(code: Int = 200, tag: String = "v0.12.0-beta", apk: Boolean = true) {
        val assets = if (apk) """[{"name":"kinora-${tag.removePrefix("v")}.apk","state":"uploaded"}]""" else "[]"
        answer.complete(HttpResult(code, """{"tag_name":"$tag","assets":$assets}""", null))
    }

    @Test fun manualCheckFindsAnUpdate() = runTest {
        val checker = checker()
        checker.checkNow()
        assertEquals(UpdateStatus.Checking, checker.state.value.status)
        assertEquals(now, store.lastAttemptMs)
        checker.checkNow()
        answer()
        assertEquals(1, requests)
        assertEquals(UpdateStatus.Available("0.12.0-beta"), checker.state.value.status)
    }

    @Test fun releaseWithoutApkIsNotOffered() = runTest {
        val checker = checker()
        checker.checkNow()
        answer(apk = false)
        assertEquals(UpdateStatus.UpToDate, checker.state.value.status)
        assertEquals("0.11.0-beta", store.latestTag)
    }

    @Test fun anAnswerThatIsNotNewerReplacesAnOldOffer() = runTest {
        store.latestTag = "0.13.0"
        val checker = checker()
        checker.checkNow()
        answer(tag = "v0.11.0-beta")
        assertEquals(UpdateStatus.UpToDate, checker.state.value.status)
    }

    @Test fun installingTheUpdateClearsTheNotice() = runTest {
        store.latestTag = "0.12.0-beta"
        assertEquals(UpdateStatus.UpToDate, checker("0.12.0-beta").state.value.status)
    }

    @Test fun repeatRightAfterAGoodAnswerAsksNothing() = runTest {
        val checker = checker()
        checker.checkNow()
        answer(tag = "v0.11.0-beta")
        now += UpdateRules.REPEAT_MS - 1
        checker.checkNow()
        assertEquals(1, requests)
        now += 1
        checker.checkNow()
        assertEquals(2, requests)
    }

    @Test fun tooManyRequestsPausesBothChecks() = runTest {
        val checker = checker()
        checker.checkNow()
        answer(code = 403)
        assertEquals(UpdateStatus.Busy, checker.state.value.status)
        now += UpdateRules.DEFAULT_PAUSE_MS - 1
        store.lastAttemptMs = 0
        checker.checkNow()
        checker.checkAutomatically(releaseBuild = true)
        assertEquals(1, requests)
        assertEquals(UpdateStatus.Busy, checker.state.value.status)
    }

    @Test fun automaticFailureIsSilentAndCounted() = runTest {
        val checker = checker()
        checker.checkAutomatically(releaseBuild = true)
        answer(code = 500)
        assertEquals(UpdateStatus.None, checker.state.value.status)
        checker.checkAutomatically(releaseBuild = true)
        assertEquals(1, requests)
    }

    @Test fun pressDuringAnAutomaticCheckShowsItsFailure() = runTest {
        val checker = checker()
        checker.checkAutomatically(releaseBuild = true)
        checker.checkNow()
        answer(code = 500)
        assertEquals(UpdateStatus.Failed, checker.state.value.status)
    }

    @Test fun openingTheScreenForgetsAFailure() = runTest {
        val checker = checker()
        checker.checkNow()
        checker.forgetFailure()
        assertEquals(UpdateStatus.Checking, checker.state.value.status)
        answer(code = 500)
        checker.forgetFailure()
        assertEquals(UpdateStatus.None, checker.state.value.status)
    }

    @Test fun switchingOffForgetsTheResultButNotTheTimes() = runTest {
        store.latestTag = "0.12.0"
        store.lastAttemptMs = now
        val checker = checker()
        checker.setAutomatic(false)
        assertNull(store.latestTag)
        assertEquals(UpdateStatus.None, checker.state.value.status)
        checker.setAutomatic(true)
        checker.checkAutomatically(releaseBuild = true)
        assertEquals(0, requests)
    }

    @Test fun switchingOffDiscardsTheRunningAutomaticCheck() = runTest {
        val checker = checker()
        checker.checkAutomatically(releaseBuild = true)
        checker.setAutomatic(false)
        answer()
        assertNull(store.latestTag)
        assertEquals(UpdateStatus.None, checker.state.value.status)
    }

    @Test fun manualCheckWorksWithTheAutomaticOneOff() = runTest {
        store.automatic = false
        val checker = checker()
        checker.checkAutomatically(releaseBuild = true)
        assertEquals(0, requests)
        checker.checkNow()
        answer()
        assertEquals(UpdateStatus.Available("0.12.0-beta"), checker.state.value.status)
    }
}
