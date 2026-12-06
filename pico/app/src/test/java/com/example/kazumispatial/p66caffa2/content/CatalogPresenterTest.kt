package com.example.kazumispatial.p66caffa2.content

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogPresenterTest {
    @Test
    fun submitsTheTrimmedTitleAndKeepsTheFirstItemForEachSubject() = runBlocking {
        val presenter = CatalogPresenter()
        val first = subject(253)
        val second = subject(7)
        val source = TestSource(searchResults = { query ->
            assertEquals("星际牛仔", query)
            listOf(first, first.copy(summary = "Duplicate"), second)
        })

        presenter.editQuery(" 星际牛仔 ")
        presenter.submit(this, source)
        yield()

        assertEquals(CatalogSearch.Results(listOf(first, second)), presenter.search)
    }

    @Test
    fun aSupersededSearchCannotReplaceResultsForTheNewQuery() = runBlocking {
        val presenter = CatalogPresenter()
        val oldStarted = CompletableDeferred<Unit>()
        val oldFinished = CompletableDeferred<Unit>()
        val newest = subject(14)
        val source = TestSource(searchResults = { query ->
            if (query == "old") {
                oldStarted.complete(Unit)
                withContext(NonCancellable) { oldFinished.await() }
                listOf(subject(7))
            } else {
                listOf(newest)
            }
        })

        try {
            presenter.editQuery("old")
            presenter.submit(this, source)
            oldStarted.await()
            presenter.editQuery("new")
            presenter.submit(this, source)
            yield()
        } finally {
            oldFinished.complete(Unit)
        }
        yield()

        assertEquals(CatalogSearch.Results(listOf(newest)), presenter.search)
    }

    @Test
    fun emptyResultsAndRetryableFailuresHaveDifferentStates() = runBlocking {
        val presenter = CatalogPresenter()
        val source = TestSource(searchResults = { query ->
            if (query == "unavailable") error("Network unavailable")
            emptyList()
        })

        presenter.editQuery("unavailable")
        presenter.submit(this, source)
        yield()
        assertEquals(CatalogSearch.Failed, presenter.search)

        presenter.editQuery("absent")
        presenter.submit(this, source)
        yield()
        assertEquals(CatalogSearch.Results(emptyList()), presenter.search)
    }

    @Test
    fun retriesDetailsForTheSelectedTitleAndClearsItWhenReturning() = runBlocking {
        val presenter = CatalogPresenter()
        val chosen = subject(253)
        val details = chosen.copy(summary = "A detailed synopsis")
        var attempts = 0
        val source = TestSource(subjectResult = { id ->
            assertEquals(chosen.id, id)
            if (attempts++ == 0) error("Network unavailable")
            details
        })

        presenter.select(chosen, this, source)
        yield()
        assertEquals(CatalogDetails.Failed(chosen), presenter.details)

        presenter.select(chosen, this, source)
        yield()
        assertEquals(CatalogDetails.Ready(details), presenter.details)

        presenter.clearDetails()
        assertEquals(CatalogDetails.Idle, presenter.details)
    }

    @Test
    fun loadsEpisodeMetadataForTheSelectedSubject() = runBlocking {
        val presenter = CatalogPresenter()
        val chosen = subject(253)
        val episode = CatalogEpisode(500, "EP 01", "One")
        val requestedSubject = CompletableDeferred<Long>()
        val source = TestSource(
            subjectResult = { chosen },
            episodeResult = { id ->
                requestedSubject.complete(id)
                listOf(episode, episode)
            },
        )

        presenter.select(chosen, this, source)
        assertEquals(chosen.id, requestedSubject.await())
        yield()

        assertEquals(CatalogDetails.Ready(chosen), presenter.details)
        assertEquals(CatalogEpisodes.Ready(listOf(episode)), presenter.episodes)
    }

    private fun subject(id: Long) = CatalogSubject(id, "Title $id", "", "", null)

    private class TestSource(
        val searchResults: suspend (String) -> List<CatalogSubject> = { emptyList() },
        val subjectResult: suspend (Long) -> CatalogSubject = { error("Unexpected detail lookup") },
        val episodeResult: suspend (Long) -> List<CatalogEpisode> = { emptyList() },
    ) : CatalogDataSourceStub() {
        override suspend fun search(query: String) = searchResults(query)
        override suspend fun subject(id: Long) = subjectResult(id)
        override suspend fun episodes(subjectId: Long): List<CatalogEpisode> = episodeResult(subjectId)
    }
}
