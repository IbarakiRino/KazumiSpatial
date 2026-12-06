package com.example.kazumispatial.p66caffa2.content

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogLibraryPresenterTest {
    @Test
    fun appendsDiscoveryPagesWithoutRepeatingTitles() = runBlocking {
        val presenter = CatalogLibraryPresenter(1L)
        val first = (1L..24L).map(::subject)
        val last = (24L..25L).map(::subject)
        val offsets = mutableListOf<Long>()
        val source = object : CatalogDataSourceStub() {
            override suspend fun discover(offset: Long): List<CatalogSubject> {
                offsets += offset
                return if (offset == 0L) first else last
            }
        }

        presenter.discover(this, source, refresh = true)
        yield()
        assertTrue(presenter.discovery.hasMore)

        presenter.discover(this, source, refresh = false)
        yield()
        assertEquals(listOf(0L, 24L), offsets)
        assertEquals((1L..25L).toList(), presenter.discovery.entries.map(CatalogSubject::id))
        assertFalse(presenter.discovery.hasMore)
    }

    @Test
    fun showsCachedDiscoveryWhenRefreshFailsAndReplacesItWhenOnline() = runBlocking {
        val presenter = CatalogLibraryPresenter(1L)
        val saved = mutableListOf(subject(5L))
        val cache = object : DiscoverCache {
            override suspend fun load() = saved.toList()
            override suspend fun save(subjects: List<CatalogSubject>) {
                saved.clear()
                saved.addAll(subjects)
            }
        }
        val attempted = CompletableDeferred<Unit>()
        val allowFirstFailure = CompletableDeferred<Unit>()
        val offsets = mutableListOf<Long>()
        val live = listOf(subject(6L))
        val source = object : CatalogDataSourceStub() {
            override suspend fun discover(offset: Long): List<CatalogSubject> {
                offsets += offset
                if (offsets.size == 1) {
                    attempted.complete(Unit)
                    allowFirstFailure.await()
                    error("offline")
                }
                return live
            }
        }

        presenter.discover(this, source, refresh = true, cache = cache)
        attempted.await()
        assertTrue(presenter.discovery.fromCache)
        assertEquals(saved, presenter.discovery.entries)
        allowFirstFailure.complete(Unit)
        yield()
        assertTrue(presenter.discovery.failed)

        presenter.discover(this, source, refresh = presenter.discovery.retryRefresh, cache = cache)
        yield()
        assertEquals(listOf(0L, 0L), offsets)
        assertEquals(live, presenter.discovery.entries)
        assertEquals(live, saved)
        assertFalse(presenter.discovery.fromCache)
        assertFalse(presenter.discovery.failed)
    }

    @Test
    fun continueWatchingWaitsForSavedProgressAndKeepsOneActiveEntryPerTitle() = runBlocking {
        val presenter = CatalogLibraryPresenter(1L)
        val saved = CompletableDeferred<Unit>()
        val source = object : CatalogDataSourceStub() {
            override suspend fun history(): List<WatchHistoryEntry> {
                assertTrue(saved.isCompleted)
                return listOf(history(1, 5), history(2, 9, 0), history(1, 7), history(3, 8), history(4, 3), history(5, 2))
            }
        }

        presenter.loadContinueWatching(this, source) { saved.await() }
        yield()
        assertTrue(presenter.continueWatching.isEmpty())
        saved.complete(Unit)
        yield()
        assertEquals(listOf(history(3, 8), history(1, 7), history(4, 3)), presenter.continueWatching)
    }

    @Test
    fun anEarlierStatusLookupCannotOverwriteTheNewlySelectedTitle() = runBlocking {
        val presenter = CatalogLibraryPresenter(1L)
        val oldStarted = CompletableDeferred<Unit>()
        val oldFinished = CompletableDeferred<Unit>()
        val source = object : CatalogDataSourceStub() {
            override suspend fun collectionStatus(subjectId: Long): Long {
                if (subjectId == 1L) {
                    oldStarted.complete(Unit)
                    withContext(NonCancellable) { oldFinished.await() }
                    return 4L
                }
                return 2L
            }
        }

        try {
            presenter.loadStatus(1L, this, source)
            oldStarted.await()
            presenter.loadStatus(2L, this, source)
            yield()
        } finally {
            oldFinished.complete(Unit)
        }
        yield()

        assertEquals(LibraryResult.Ready(2L), presenter.status)
    }

    @Test
    fun reloadsTheLocalListAfterSavingTheSelectedTitlesStatus() = runBlocking {
        val presenter = CatalogLibraryPresenter(1L)
        val selected = subject(4L)
        var savedStatus = 0L
        val listReloaded = CompletableDeferred<Unit>()
        val source = object : CatalogDataSourceStub() {
            override suspend fun collections(): List<CatalogCollectionEntry> {
                if (savedStatus == 0L) return emptyList()
                listReloaded.complete(Unit)
                return listOf(CatalogCollectionEntry(selected, savedStatus, 1L))
            }

            override suspend fun collectionStatus(subjectId: Long) = savedStatus

            override suspend fun setCollectionStatus(subject: CatalogSubject, status: Long): Long {
                assertEquals(selected, subject)
                savedStatus = status
                return savedStatus
            }
        }

        presenter.loadCollections(this, source)
        presenter.loadStatus(selected.id, this, source)
        yield()
        presenter.setStatus(selected, 3L, this, source)
        listReloaded.await()
        yield()

        assertEquals(LibraryResult.Ready(3L), presenter.status)
        assertEquals(
            LibraryResult.Ready(listOf(CatalogCollectionEntry(selected, 3L, 1L))),
            presenter.collection,
        )
    }

    private fun subject(id: Long) = CatalogSubject(id, "Title $id", "", "", null)

    private fun history(id: Long, timestamp: Long, position: Long = 30_000L) = WatchHistoryEntry(
        WatchSelection(subject(id), "fixture", "/series/$id", WatchEpisode("Main", "Episode", "", 1L, 1L)),
        position,
        timestamp,
    )
}
