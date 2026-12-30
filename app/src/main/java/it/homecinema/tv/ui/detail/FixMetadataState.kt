package it.homecinema.tv.ui.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.homecinema.tv.library.TitleResult
import it.homecinema.tv.library.tmdb.SearchOutcome
import it.homecinema.tv.library.tmdb.TitleHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** What "Fix metadata" shows under the search field. */
internal sealed interface SearchPhase {
    /** Nothing has been searched: the file gave no title. */
    data object Idle : SearchPhase
    data object Loading : SearchPhase
    data class Results(val hits: List<TitleHit>) : SearchPhase
    data object Empty : SearchPhase
    data object NoKey : SearchPhase
    data object InvalidKey : SearchPhase
    data object Unreachable : SearchPhase
}

/** The change being made: a result, by id, or the reset. */
internal sealed interface Applying {
    data class Hit(val id: Int) : Applying
    data object Reset : Applying
}

internal enum class FixFailure { FAILED, RESET_FAILED, NOT_SAVED }

/**
 * The state of "Fix metadata" for one title. One search at a time: a new one cancels the one before. [fix] and
 * [reset] run in the repository's scope, so leaving the screen does not stop them. Nothing here logs.
 */
internal class FixMetadataState(
    private val scope: CoroutineScope,
    initialQuery: String,
    /** Second argument: the search is the automatic one, of the file's own title. */
    private val search: suspend (String, Boolean) -> SearchOutcome,
    private val fix: (Int) -> Deferred<TitleResult>,
    private val reset: () -> Deferred<TitleResult>,
    hasFix: suspend () -> Boolean,
    /** Called before the rows, or the field, give way to the key page: the focus must go somewhere first. */
    private val beforeKeyPage: () -> Unit = {},
) {
    var query by mutableStateOf(initialQuery.trim())
        private set
    var phase by mutableStateOf<SearchPhase>(SearchPhase.Idle)
        private set
    /** Counts the searches started. */
    var searchNumber by mutableIntStateOf(0)
        private set
    var applying by mutableStateOf<Applying?>(null)
        private set
    var failure by mutableStateOf<FixFailure?>(null)
        private set
    var canReset by mutableStateOf(false)
        private set
    /** The change is made: the panel closes. */
    var done by mutableStateOf(false)
        private set

    private var searching: Job? = null
    /** Nothing has been typed yet: the query is the file's. */
    private var automatic = true

    init {
        scope.launch { canReset = hasFix() }
        if (query.isNotEmpty()) run()
    }

    fun submit(text: String) {
        val next = text.trim()
        if (next.isEmpty() || applying != null) return
        query = next
        automatic = false
        run()
    }

    fun retry() {
        if (applying == null && query.isNotEmpty()) run()
    }

    fun apply(id: Int) = change(Applying.Hit(id)) { fix(id) }

    fun applyReset() = change(Applying.Reset) { reset() }

    private fun run() {
        searching?.cancel()
        failure = null
        phase = SearchPhase.Loading
        searchNumber++
        val asked = query
        val own = automatic
        searching = scope.launch {
            val outcome = search(asked, own)
            ensureActive()
            if (outcome == SearchOutcome.NoKey) beforeKeyPage()
            phase = when (outcome) {
                is SearchOutcome.Found ->
                    if (outcome.hits.isEmpty()) SearchPhase.Empty else SearchPhase.Results(outcome.hits)
                SearchOutcome.NoKey -> SearchPhase.NoKey
                SearchOutcome.InvalidKey -> SearchPhase.InvalidKey
                SearchOutcome.Unreachable -> SearchPhase.Unreachable
            }
        }
    }

    private fun change(what: Applying, start: () -> Deferred<TitleResult>) {
        if (applying != null) return
        applying = what
        failure = null
        // Started here, not in [scope]: it must be asked even if the panel closes at once.
        val pending = start()
        scope.launch {
            when (pending.await()) {
                // [applying] stays: nothing else can be chosen while the panel closes.
                is TitleResult.Done -> done = true
                TitleResult.NoKey -> stop {
                    beforeKeyPage()
                    phase = SearchPhase.NoKey
                }
                TitleResult.InvalidKey -> stop {
                    beforeKeyPage()
                    phase = SearchPhase.InvalidKey
                }
                TitleResult.NotSaved -> stop { failure = FixFailure.NOT_SAVED }
                TitleResult.Unreachable, TitleResult.NotFound, TitleResult.Gone -> stop {
                    failure = if (what == Applying.Reset) FixFailure.RESET_FAILED else FixFailure.FAILED
                }
            }
        }
    }

    private fun stop(outcome: () -> Unit) {
        applying = null
        outcome()
    }
}
