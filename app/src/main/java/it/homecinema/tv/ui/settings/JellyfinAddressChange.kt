package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.jellyfin.JellyfinAddress
import it.homecinema.tv.data.jellyfin.JellyfinException
import it.homecinema.tv.data.jellyfin.JellyfinMove
import it.homecinema.tv.data.jellyfin.JellyfinSearch
import it.homecinema.tv.data.jellyfin.JellyfinSession
import it.homecinema.tv.source.JellyfinSource
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/* The new address of a saved source's server (tested on the JVM). The token goes to it only once accepted. */

sealed interface JellyfinAddressStep {
    data object Searching : JellyfinAddressStep
    data object Working : JellyfinAddressStep

    /** To be accepted by the user. */
    class Found(val move: JellyfinMove, val before: JellyfinAddress) : JellyfinAddressStep {
        override fun toString() = "Found"
    }

    class SameAddress(val address: JellyfinAddress) : JellyfinAddressStep {
        override fun toString() = "SameAddress"
    }

    data object NotFound : JellyfinAddressStep
    class NotHome(val host: String) : JellyfinAddressStep {
        override fun toString() = "NotHome"
    }

    class Untrusted(val address: JellyfinAddress, val certificate: Boolean) : JellyfinAddressStep {
        override fun toString() = "Untrusted"
    }

    data object NoAnswer : JellyfinAddressStep

    /** Found over HTTP only, for a server signed in to over HTTPS. */
    data object HttpsSaved : JellyfinAddressStep
    data object OtherServer : JellyfinAddressStep

    /** There is no sign-in to move: signing in again comes first. */
    data object SignInExpired : JellyfinAddressStep
    data object Failed : JellyfinAddressStep

    /** Saved. */
    data object Done : JellyfinAddressStep
}

/** [savedAddress] is the source's address now; null if there is none. */
class JellyfinAddressFlow(
    private val session: JellyfinSession,
    private val discovery: suspend () -> JellyfinSearch,
    private val savedAddress: suspend () -> JellyfinAddress?,
    private val source: JellyfinSource,
) {
    private val _step = MutableStateFlow<JellyfinAddressStep>(JellyfinAddressStep.Searching)
    val step: StateFlow<JellyfinAddressStep> = _step.asStateFlow()

    private var last: suspend () -> Unit = {}

    suspend fun retry() = last()

    /** Looks for the server with the source's id somewhere else on the home network. */
    suspend fun search() {
        last = ::search
        _step.value = JellyfinAddressStep.Searching
        guarded(emptyList()) {
            val before = savedAddress() ?: throw JellyfinException(JellyfinException.Kind.SIGN_IN)
            val result = discovery()
            val own = result.servers.filter { it.serverId == source.serverId }.map { it.address }
            val others = own.filter { it != before }
            val refused = result.refused.firstOrNull { it.serverId == source.serverId }
            _step.value = when {
                others.isNotEmpty() -> JellyfinAddressStep.Found(session.findAddress(source, others), before)
                own.isNotEmpty() -> JellyfinAddressStep.SameAddress(before)
                refused != null -> JellyfinAddressStep.Untrusted(
                    refused.address, refused.kind == JellyfinException.Kind.CERTIFICATE,
                )
                else -> JellyfinAddressStep.NotFound
            }
        }
    }

    suspend fun typed(text: String) {
        last = { typed(text) }
        val candidates = JellyfinAddress.typed(text)
        if (candidates.isEmpty()) {
            _step.value = JellyfinAddressStep.NoAnswer
            return
        }
        _step.value = JellyfinAddressStep.Working
        var refused: JellyfinAddress? = null
        guarded(candidates, { refused }) {
            val before = savedAddress() ?: throw JellyfinException(JellyfinException.Kind.SIGN_IN)
            val move = session.findAddress(source, text) { refused = it }
            _step.value = if (move.found.address == before) {
                JellyfinAddressStep.SameAddress(before)
            } else {
                JellyfinAddressStep.Found(move, before)
            }
        }
    }

    /** The user accepted the address of [JellyfinAddressStep.Found]. */
    suspend fun confirm() {
        val found = _step.value as? JellyfinAddressStep.Found ?: return
        _step.value = JellyfinAddressStep.Working
        guarded(emptyList()) {
            // False: the sign-in or its address changed meanwhile.
            _step.value = if (session.confirm(found.move)) JellyfinAddressStep.Done else JellyfinAddressStep.Failed
        }
    }

    /** [refused]: the candidate whose certificate or TLS was refused, if it was one. */
    private suspend fun guarded(
        candidates: List<JellyfinAddress>,
        refused: () -> JellyfinAddress? = { null },
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinException) {
            val first = candidates.firstOrNull()
            _step.value = when (e.kind) {
                JellyfinException.Kind.SIGN_IN -> JellyfinAddressStep.SignInExpired
                JellyfinException.Kind.NOT_SECURE -> JellyfinAddressStep.HttpsSaved
                JellyfinException.Kind.OTHER_SERVER -> JellyfinAddressStep.OtherServer
                JellyfinException.Kind.NOT_PRIVATE ->
                    first?.let { JellyfinAddressStep.NotHome(it.url.host) } ?: JellyfinAddressStep.NoAnswer
                JellyfinException.Kind.CERTIFICATE, JellyfinException.Kind.TLS ->
                    (refused() ?: first)?.let {
                        JellyfinAddressStep.Untrusted(it, e.kind == JellyfinException.Kind.CERTIFICATE)
                    } ?: JellyfinAddressStep.Failed
                else -> JellyfinAddressStep.NoAnswer
            }
        } catch (_: Exception) {
            _step.value = JellyfinAddressStep.Failed
        }
    }
}
