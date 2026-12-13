package com.example.kazumispatial.p66caffa2.content

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodeNavigationTest {
    private val subject = CatalogSubject(253, "Cowboy Bebop", "星际牛仔", "", null)
    private val current = WatchEpisode("Main", "Two", "https://fixture.example/02.mp4", roadIndex = 1L, number = 2L)
    private val previous = current.copy(title = "One", url = "https://fixture.example/01.mp4", number = 1L)
    private val next = current.copy(title = "Three", url = "https://fixture.example/03.mp4", number = 3L)
    private val selection = WatchSelection(subject, "fixture", "/series", current)

    @Test
    fun selectsTheExactNeighborWithinTheSameRoad() {
        val otherRoad = next.copy(road = "Mirror", roadIndex = 0L)
        val entries = listOf(otherRoad, next, current, previous)

        assertEquals(previous, adjacentEpisode(current, entries, -1L))
        assertEquals(next, adjacentEpisode(current, entries, 1L))
    }

    @Test
    fun doesNotSilentlySkipAMissingEpisode() {
        val later = next.copy(number = 4L)
        val otherRoad = next.copy(roadIndex = 0L)

        assertNull(adjacentEpisode(current, listOf(current, later, otherRoad), 1L))
    }

    @Test
    fun autoNextResolvesTheFreshUrlAndStartsAtTheBeginning() = runBlocking {
        val refreshed = next.copy(url = "https://fixture.example/03.mp4?issued=2")
        val media = WatchMedia(refreshed.url, false, null, null)
        val episodes = listOf(current, refreshed)
        val source = object : CatalogDataSourceStub() {
            override suspend fun ruleEpisodes(ruleId: String, source: String): List<WatchEpisode> {
                assertEquals(selection.ruleId, ruleId)
                assertEquals(selection.source, source)
                return episodes
            }

            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia {
                assertEquals(refreshed.url, episodeUrl)
                return media
            }

            override suspend fun savedPosition(selection: WatchSelection): Long =
                error("Auto next must not read an older bookmark")
        }

        assertEquals(
            WatchPlayback(media, selection.copy(episode = refreshed), 0L, episodes),
            resolveAdjacentPlayback(selection, 1L, automatic = true, source),
        )
    }

    @Test
    fun manualPreviousRestoresThatEpisodesSavedPosition() = runBlocking {
        val media = WatchMedia(previous.url, false, null, null)
        val episodes = listOf(previous, current)
        val source = object : CatalogDataSourceStub() {
            override suspend fun ruleEpisodes(ruleId: String, source: String) = episodes
            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String) = media
            override suspend fun savedPosition(selection: WatchSelection): Long {
                assertEquals(previous, selection.episode)
                return 15_000L
            }
        }

        assertEquals(
            WatchPlayback(media, selection.copy(episode = previous), 15_000L, episodes),
            resolveAdjacentPlayback(selection, -1L, automatic = false, source),
        )
    }

    @Test
    fun manualEpisodeChangeForIndependentSourceDoesNotReadBangumiHistory() = runBlocking {
        val independent = selection.copy(subject = null, title = "Source-only series")
        val media = WatchMedia(next.url, false, null, null)
        val episodes = listOf(current, next)
        var bookmarkReads = 0
        val source = object : CatalogDataSourceStub() {
            override suspend fun ruleEpisodes(ruleId: String, source: String) = episodes
            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String) = media
            override suspend fun savedPosition(selection: WatchSelection): Long {
                bookmarkReads++
                return 15_000L
            }
        }

        assertEquals(
            WatchPlayback(media, independent.copy(episode = next), 0L, episodes),
            resolvePickedPlayback(independent, next, source),
        )
        assertEquals(0, bookmarkReads)
    }

    @Test
    fun explicitPickKeepsTheChosenRoadAcrossReorderingAndRefreshedLinks() = runBlocking {
        val picked = current.copy(
            road = "Mirror", title = "Nine", url = "https://fixture.example/09.mp4?issued=1",
            roadIndex = 2L, number = 9L,
        )
        val refreshed = picked.copy(roadIndex = 3L, url = "https://fixture.example/09.mp4?issued=2")
        val otherRoad = refreshed.copy(road = "Other Mirror", roadIndex = 2L, url = picked.url)
        val entries = listOf(current, otherRoad, refreshed)
        val media = WatchMedia(refreshed.url, false, null, null)
        val source = object : CatalogDataSourceStub() {
            override suspend fun ruleEpisodes(ruleId: String, source: String): List<WatchEpisode> {
                assertEquals(selection.ruleId, ruleId)
                assertEquals(selection.source, source)
                return entries
            }

            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia {
                assertEquals(refreshed.url, episodeUrl)
                return media
            }

            override suspend fun savedPosition(selection: WatchSelection): Long {
                assertEquals(refreshed, selection.episode)
                return 45_000L
            }
        }

        assertEquals(
            WatchPlayback(media, selection.copy(episode = refreshed), 45_000L, entries),
            resolvePickedPlayback(selection, picked, source),
        )
    }

    @Test
    fun explicitPickCannotSwitchToADifferentMediaAtTheOldSlot() = runBlocking {
        val replacement = next.copy(url = "https://fixture.example/wrong.mp4")
        val source = object : CatalogDataSourceStub() {
            override suspend fun ruleEpisodes(ruleId: String, source: String) = listOf(current, replacement)
            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia =
                error("A vanished choice must not resolve its replacement")
        }
        assertNull(resolvePickedPlayback(selection, next, source))
    }

    @Test
    fun explicitPickCannotGuessBetweenAmbiguousRefreshedRoads() = runBlocking {
        val picked = next.copy(url = "https://fixture.example/03.mp4?issued=1")
        val first = picked.copy(roadIndex = 2L, url = "https://fixture.example/03.mp4?issued=2")
        val duplicate = picked.copy(roadIndex = 3L, url = "https://fixture.example/03.mp4?issued=3")
        val source = object : CatalogDataSourceStub() {
            override suspend fun ruleEpisodes(ruleId: String, source: String) = listOf(current, first, duplicate)
            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia =
                error("Ambiguous identities must not resolve a guessed route")
        }
        assertNull(resolvePickedPlayback(selection, picked, source))
    }

    @Test
    fun theCurrentEpisodeDoesNotRunAnExplicitSelectionRequest() = runBlocking {
        assertNull(resolvePickedPlayback(selection, current, object : CatalogDataSourceStub() {}))
    }
}
