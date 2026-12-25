package it.homecinema.tv.library

import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.SourceProblem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlexPendingTest {
    @Test
    fun `a plex source cannot be read yet and keeps its saved library`() = runTest {
        val source = PlexSource("machine-a", "account-a", "Test server", setOf("1"))
        val saved = Library(sourceId = source.id, lastScanMs = 1, movies = emptyList<MovieItem>())
        val store = object : LibraryStore {
            var library: Library? = saved
            override suspend fun load() = library
            override suspend fun save(library: Library) {
                this.library = library
            }
            override suspend fun clear() {
                library = null
            }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val enricher = MetadataEnricher({ null }, { 2L })
        val repo = LibraryRepository(
            storeFor = { store },
            accessFor = { error("not a folder") },
            enricherFor = { enricher },
            scope = CoroutineScope(dispatcher),
            currentYear = { 2026 },
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
        )

        repo.activate(source)
        advanceUntilIdle()

        assertEquals(SourceProblem.Kind.OTHER, (repo.status.value as ScanStatus.Offline).kind)
        assertEquals(saved, repo.library.value)
        assertEquals(saved, store.library)

        repo.refresh(source, force = true)
        advanceUntilIdle()

        assertEquals(SourceProblem.Kind.OTHER, (repo.status.value as ScanStatus.Offline).kind)
        assertEquals(saved, repo.library.value)
        assertEquals(saved, store.library)
    }
}
