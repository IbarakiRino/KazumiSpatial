package com.example.kazumispatial.p66caffa2.content

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryPlaybackTest {
    private val subject = CatalogSubject(253, "Cowboy Bebop", "星际牛仔", "", null)
    private val saved = WatchEpisode("Main", "Episode three", "https://fixture.example/03.m3u8?issued=1", 1L, 3L)
    private val record = WatchSelection(subject, "fixture", "/series", saved)

    @Test
    fun refreshesAnExpiringMediaUrlBeforeRestoringTheSavedPosition() = runBlocking {
        val latest = saved.copy(url = "https://fixture.example/03.m3u8?issued=2")
        val media = WatchMedia(latest.url, true, null, null)
        val source = object : CatalogDataSourceStub() {
            override suspend fun ruleEpisodes(ruleId: String, source: String): List<WatchEpisode> {
                assertEquals(record.ruleId, ruleId)
                assertEquals(record.source, source)
                return listOf(latest)
            }

            override suspend fun savedPosition(selection: WatchSelection): Long {
                assertEquals(record, selection)
                return 90_000L
            }

            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia {
                assertEquals(latest.url, episodeUrl)
                return media
            }
        }

        assertEquals(
            WatchPlayback(media, record.copy(episode = latest), 90_000L, listOf(latest)),
            resolveHistoryPlayback(WatchHistoryEntry(record, 90_000L, 123L), source),
        )
    }

    @Test
    fun retainsAnExactEpisodeAfterRoadReordering() {
        val moved = saved.copy(roadIndex = 2L)
        val replacement = saved.copy(url = "https://fixture.example/unrelated.m3u8")
        assertEquals(moved, findHistoryEpisode(saved, listOf(replacement, moved)))
    }

    @Test
    fun refusesToPlayADifferentEpisodeFromTheSavedSlot() {
        val replacement = saved.copy(title = "Episode four", url = "https://fixture.example/04.m3u8")
        assertNull(findHistoryEpisode(saved, listOf(replacement)))
    }
}
