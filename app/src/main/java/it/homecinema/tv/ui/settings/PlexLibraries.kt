package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.plex.PlexException
import it.homecinema.tv.data.plex.PlexGet
import it.homecinema.tv.data.plex.PlexSection
import it.homecinema.tv.data.plex.container
import it.homecinema.tv.source.PlexSource
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/*
 * Choosing the libraries of a server, at sign-in and on a saved source (tested on the JVM). No state here may put
 * a server or library name in a `toString()`.
 */

/** A movie or TV library of a server. */
class PlexLibraryRow(val key: String, val title: String, val movies: Boolean) {
    override fun toString() = "PlexLibraryRow"
}

/** The movie and TV libraries among [sections], those whose key can be saved. */
fun plexLibraries(sections: List<PlexSection>): List<PlexLibraryRow> = sections.mapNotNull { section ->
    val key = section.key
    if ((section.type != "movie" && section.type != "show") || key.isNullOrEmpty() || ',' in key) return@mapNotNull null
    PlexLibraryRow(key, section.title.orEmpty(), section.type == "movie")
}.distinctBy { it.key }

/** The libraries listed by a server and the ones checked, which are always among them. */
class PlexLibraryChoice(val rows: List<PlexLibraryRow>, checked: Set<String>) {
    val checked: Set<String> = rows.mapNotNull { row -> row.key.takeIf { it in checked } }.toSet()

    /** With nothing checked there is nothing to read. */
    val canContinue: Boolean get() = checked.isNotEmpty()

    fun toggle(key: String) = PlexLibraryChoice(rows, if (key in checked) checked - key else checked + key)

    /** The source of [accountId] on a server, reading the checked libraries. */
    fun source(machineId: String, accountId: String, serverName: String) = PlexSource(
        machineId, accountId, serverName, checked,
        sectionNames = rows.filter { it.key in checked }.map { it.title }.filter { it.isNotBlank() },
    )

    override fun toString() = "PlexLibraryChoice"
}

sealed interface PlexLibrariesStep {
    data object Loading : PlexLibrariesStep

    /** [gone]: a library that was chosen is not on the server any more, and saving drops it. */
    class Choose(val choice: PlexLibraryChoice, val gone: Boolean) : PlexLibrariesStep {
        override fun toString() = "Choose"
    }

    data object Unreachable : PlexLibrariesStep
    data object SignInExpired : PlexLibrariesStep
    data object Failed : PlexLibrariesStep
    data object NoLibraries : PlexLibrariesStep
}

/** The libraries of a saved source: the ones it reads are checked. */
class PlexLibraryEditor(private val server: PlexGet, private val source: PlexSource) {
    private val _step = MutableStateFlow<PlexLibrariesStep>(PlexLibrariesStep.Loading)
    val step: StateFlow<PlexLibrariesStep> = _step.asStateFlow()

    /** Reads the list from the server; again after a failure. */
    suspend fun load() {
        _step.value = PlexLibrariesStep.Loading
        _step.value = try {
            val rows = plexLibraries(
                server.get(source, listOf("library", "sections"), emptyMap(), null)
                    .container().directories.orEmpty(),
            )
            if (rows.isEmpty()) {
                PlexLibrariesStep.NoLibraries
            } else {
                val listed = rows.mapTo(HashSet()) { it.key }
                PlexLibrariesStep.Choose(PlexLibraryChoice(rows, source.sections), !listed.containsAll(source.sections))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PlexException) {
            when (e.kind) {
                PlexException.Kind.UNAUTHORIZED -> PlexLibrariesStep.SignInExpired
                PlexException.Kind.NO_SERVER, PlexException.Kind.NETWORK, PlexException.Kind.RENEWAL_FAILED ->
                    PlexLibrariesStep.Unreachable
                else -> PlexLibrariesStep.Failed
            }
        } catch (_: Exception) {
            PlexLibrariesStep.Failed // the accounts file, for instance
        }
    }

    fun toggle(key: String) {
        val now = _step.value as? PlexLibrariesStep.Choose ?: return
        _step.value = PlexLibrariesStep.Choose(now.choice.toggle(key), now.gone)
    }

    /** The source as chosen; null while nothing is checked or listed. */
    fun chosen(): PlexSource? {
        val choice = (_step.value as? PlexLibrariesStep.Choose)?.choice ?: return null
        if (!choice.canContinue) return null
        return choice.source(source.machineId, source.accountId, source.serverName)
    }
}
