package it.homecinema.tv.ui.detail

import it.homecinema.tv.library.TitleResult
import it.homecinema.tv.library.tmdb.SearchOutcome
import it.homecinema.tv.library.tmdb.TitleHit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FixMetadataStateTest {
    private val asked = ArrayList<String>()
    private val cancelled = ArrayList<String>()
    private val answers = HashMap<String, CompletableDeferred<SearchOutcome>>()
    private val changes = ArrayList<String>()
    private val flags = ArrayList<Boolean>()
    private var result = CompletableDeferred<TitleResult>()

    private fun found(id: Int) = SearchOutcome.Found(listOf(TitleHit(id, "T$id", null, null, null)))

    private fun answer(query: String) = answers.getOrPut(query) { CompletableDeferred() }

    private fun TestScope.state(
        query: String = "Dune 2021",
        hasFix: Boolean = false,
        search: (suspend (String) -> SearchOutcome)? = null,
    ) = FixMetadataState(
        scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
        initialQuery = query,
        search = { q, automatic ->
            flags += automatic
            search?.invoke(q) ?: run {
                asked += q
                try {
                    answer(q).await()
                } finally {
                    if (!answer(q).isCompleted) cancelled += q
                }
            }
        },
        fix = { changes += "fix:$it"; result },
        reset = { changes += "reset"; result },
        hasFix = { hasFix },
    )

    @Test
    fun `it searches the file's title at once, and nothing without one`() = runTest {
        val state = state(hasFix = true)
        assertEquals(SearchPhase.Loading, state.phase)
        answer("Dune 2021").complete(found(1))
        advanceUntilIdle()
        assertEquals(listOf("Dune 2021"), asked)
        assertEquals(SearchPhase.Results(found(1).hits), state.phase)
        assertTrue(state.canReset)

        val blank = state(query = " ")
        advanceUntilIdle()
        assertEquals(SearchPhase.Idle, blank.phase)
        assertEquals(1, asked.size)
    }

    @Test
    fun `a new search cancels the one before`() = runTest {
        val state = state()
        advanceUntilIdle()
        state.submit("  Alien ")
        advanceUntilIdle()
        assertEquals(listOf("Dune 2021"), cancelled)
        answer("Alien").complete(found(2))
        advanceUntilIdle()
        assertEquals("Alien", state.query)
        assertEquals(listOf(true, false), flags)
        assertEquals(SearchPhase.Results(found(2).hits), state.phase)
        state.submit("   ")
        advanceUntilIdle()
        assertEquals(listOf("Dune 2021", "Alien"), asked)
    }

    @Test
    fun `an old search that answers anyway is not shown`() = runTest {
        val old = CompletableDeferred<SearchOutcome>()
        val state = state(search = { q ->
            if (q == "Dune 2021") withContext(NonCancellable) { old.await() } else found(2)
        })
        advanceUntilIdle()
        state.submit("Alien")
        advanceUntilIdle()
        old.complete(found(1))
        advanceUntilIdle()
        assertEquals(SearchPhase.Results(found(2).hits), state.phase)
    }

    @Test
    fun `each outcome of a search has its phase, and retry asks again`() = runTest {
        val cases = listOf(
            SearchOutcome.Found(emptyList()) to SearchPhase.Empty,
            SearchOutcome.NoKey to SearchPhase.NoKey,
            SearchOutcome.InvalidKey to SearchPhase.InvalidKey,
            SearchOutcome.Unreachable to SearchPhase.Unreachable,
        )
        var next: SearchOutcome = SearchOutcome.Unreachable
        val state = state(search = { next })
        for ((outcome, phase) in cases) {
            next = outcome
            val before = state.searchNumber
            state.retry()
            advanceUntilIdle()
            assertEquals(phase, state.phase)
            assertTrue(state.searchNumber > before)
        }
    }

    @Test
    fun `while a change is made nothing else is taken, then the panel closes`() = runTest {
        val state = state()
        answer("Dune 2021").complete(found(1))
        advanceUntilIdle()
        state.apply(1)
        assertEquals(Applying.Hit(1), state.applying)
        state.apply(2)
        state.applyReset()
        state.submit("Alien")
        assertEquals(listOf("fix:1"), changes)
        assertEquals("Dune 2021", state.query)
        result.complete(TitleResult.Done("m:x"))
        advanceUntilIdle()
        assertTrue(state.done)
    }

    @Test
    fun `each failure of a change has its state`() = runTest {
        val state = state()
        answer("Dune 2021").complete(found(1))
        advanceUntilIdle()
        val failures = mapOf(
            TitleResult.NotSaved to FixFailure.NOT_SAVED,
            TitleResult.Unreachable to FixFailure.RESET_FAILED,
            TitleResult.NotFound to FixFailure.RESET_FAILED,
            TitleResult.Gone to FixFailure.RESET_FAILED,
        )
        for ((outcome, failure) in failures) {
            result = CompletableDeferred(outcome)
            state.applyReset()
            advanceUntilIdle()
            assertEquals(failure, state.failure)
            assertNull(state.applying)
            assertEquals(SearchPhase.Results(found(1).hits), state.phase)
        }
        result = CompletableDeferred(TitleResult.Unreachable)
        state.apply(1)
        advanceUntilIdle()
        assertEquals(FixFailure.FAILED, state.failure)
        val keys = mapOf(TitleResult.NoKey to SearchPhase.NoKey, TitleResult.InvalidKey to SearchPhase.InvalidKey)
        for ((outcome, phase) in keys) {
            result = CompletableDeferred(outcome)
            state.apply(1)
            advanceUntilIdle()
            assertEquals(phase, state.phase)
            assertNull(state.failure)
        }
        assertTrue(!state.done)
    }
}
