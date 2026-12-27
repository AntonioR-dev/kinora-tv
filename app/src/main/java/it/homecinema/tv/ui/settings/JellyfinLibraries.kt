package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.jellyfin.JellyfinException
import it.homecinema.tv.data.jellyfin.JellyfinGet
import it.homecinema.tv.data.jellyfin.JellyfinView
import it.homecinema.tv.data.jellyfin.JellyfinViews
import it.homecinema.tv.data.jellyfin.decoded
import it.homecinema.tv.data.jellyfin.serverText
import it.homecinema.tv.source.JellyfinSource
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/* The libraries of a Jellyfin server, at sign-in and on a saved source (tested on the JVM). */

/** The movie and TV libraries, and the names of the mixed ones, which are shown but cannot be picked. */
class JellyfinLibraryList(val rows: List<PlexLibraryRow>, val mixed: List<String>) {
    override fun toString() = "JellyfinLibraryList"
}

/** Of the libraries of a user, those whose id can be saved. Music, photos and the like are left out. */
fun jellyfinLibraries(views: List<JellyfinView>): JellyfinLibraryList {
    val rows = views.mapNotNull { view ->
        val id = view.id
        val type = view.collectionType
        if ((type != "movies" && type != "tvshows") || id.isNullOrEmpty() || ',' in id) return@mapNotNull null
        PlexLibraryRow(id, serverText(view.name.orEmpty()), type == "movies")
    }.distinctBy { it.key }
    val mixed = views.filter { it.collectionType == null || it.collectionType == "mixed" }
        .mapNotNull { view -> serverText(view.name.orEmpty()).takeIf { it.isNotBlank() } }
    return JellyfinLibraryList(rows, mixed)
}

/** The source of a user of a server, reading the checked libraries of [choice]. */
fun jellyfinSource(serverId: String, userId: String, serverName: String, choice: PlexLibraryChoice) = JellyfinSource(
    serverId, userId, serverName, choice.checked,
    sectionNames = choice.rows.filter { it.key in choice.checked }.map { it.title }.filter { it.isNotBlank() },
)

sealed interface JellyfinLibrariesStep {
    data object Loading : JellyfinLibrariesStep

    /** [gone]: a library that was chosen is not on the server any more, and saving drops it. */
    class Choose(val choice: PlexLibraryChoice, val mixed: List<String>, val gone: Boolean) : JellyfinLibrariesStep {
        override fun toString() = "Choose"
    }

    data object Unreachable : JellyfinLibrariesStep
    data object SignInExpired : JellyfinLibrariesStep
    data object Failed : JellyfinLibrariesStep
    data object NoLibraries : JellyfinLibrariesStep
}

/** The libraries of a saved source: the ones it reads are checked. */
class JellyfinLibraryEditor(private val server: JellyfinGet, private val source: JellyfinSource) {
    private val _step = MutableStateFlow<JellyfinLibrariesStep>(JellyfinLibrariesStep.Loading)
    val step: StateFlow<JellyfinLibrariesStep> = _step.asStateFlow()

    /** Reads the list from the server; again after a failure. */
    suspend fun load() {
        _step.value = JellyfinLibrariesStep.Loading
        _step.value = try {
            val list = jellyfinLibraries(
                server.get(source, listOf("UserViews"), emptyMap()).decoded(JellyfinViews.serializer()).items,
            )
            if (list.rows.isEmpty()) {
                JellyfinLibrariesStep.NoLibraries
            } else {
                val listed = list.rows.mapTo(HashSet()) { it.key }
                JellyfinLibrariesStep.Choose(
                    PlexLibraryChoice(list.rows, source.sections), list.mixed, !listed.containsAll(source.sections),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinException) {
            when (e.kind) {
                JellyfinException.Kind.SIGN_IN -> JellyfinLibrariesStep.SignInExpired
                JellyfinException.Kind.NOT_AVAILABLE, JellyfinException.Kind.INVALID_REQUEST ->
                    JellyfinLibrariesStep.Failed
                else -> JellyfinLibrariesStep.Unreachable
            }
        } catch (_: Exception) {
            JellyfinLibrariesStep.Failed // the accounts file, for instance
        }
    }

    fun toggle(key: String) {
        val now = _step.value as? JellyfinLibrariesStep.Choose ?: return
        _step.value = JellyfinLibrariesStep.Choose(now.choice.toggle(key), now.mixed, now.gone)
    }

    /** The source as chosen; null while nothing is checked or listed. */
    fun chosen(): JellyfinSource? {
        val choice = (_step.value as? JellyfinLibrariesStep.Choose)?.choice ?: return null
        if (!choice.canContinue) return null
        return jellyfinSource(source.serverId, source.userId, source.serverName, choice)
    }
}
