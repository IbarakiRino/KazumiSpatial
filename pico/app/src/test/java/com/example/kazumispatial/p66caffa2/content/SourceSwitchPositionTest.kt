package com.example.kazumispatial.p66caffa2.content

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceSwitchPositionTest {
    private val title = CatalogSubject(253, "Fixture", "", "", null)
    private val currentEpisode = WatchEpisode("A", "Episode two", "https://one.example/02.mp4", number = 2)
    private val previous = WatchSelection(title, "primary", "/anime", currentEpisode)
    private val transition = WatchSourceSwitch(previous, 23_000, playing = false)
    private val replacement = currentEpisode.copy(road = "B", url = "https://two.example/episode02.m3u8")

    @Test
    fun sameNumberAndLabelKeepPositionAcrossRules() {
        val next = previous.copy(ruleId = "alternate", episode = replacement.copy(title = " Episode Two "))

        assertEquals(23_000L, sourceSwitchPosition(transition, next, forceKeepPosition = false))
        assertEquals(0L, sourceSwitchPosition(transition.copy(positionMs = 0L), next, forceKeepPosition = false))
    }

    @Test
    fun differentLabelsRequireExplicitPositionRetention() {
        val next = previous.copy(ruleId = "alternate", episode = replacement.copy(title = "Different numbering"))

        assertNull(sourceSwitchPosition(transition, next, forceKeepPosition = false))
        assertEquals(23_000L, sourceSwitchPosition(transition, next, forceKeepPosition = true))
        assertNull(
            sourceSwitchPosition(transition, next.copy(subject = title.copy(id = 765)), forceKeepPosition = true),
        )
    }

    @Test
    fun switchingTheSelectedEpisodeKeepsPauseAndDoesNotUseTheOtherSourcesBookmark() = runBlocking {
        val presenter = WatchPresenter(WatchRequest(title, null, transition))
        val rule = WatchRule("alternate", "Alternate")
        val match = WatchMatch("Fixture", "/alternate")
        val media = WatchMedia(replacement.url, true, null, null)
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(rule)
            override suspend fun searchRule(ruleId: String, query: String) = listOf(match)
            override suspend fun ruleEpisodes(ruleId: String, source: String) = listOf(replacement)
            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String) = media
            override suspend fun savedPosition(selection: WatchSelection): Long = error("Unexpected bookmark read")
        }

        presenter.loadRules(this, source)
        withTimeout(2_000L) {
            while (presenter.groups.singleOrNull()?.status != WatchSearchStatus.Complete) yield()
        }
        presenter.chooseMatch(rule, match, this, source)
        withTimeout(2_000L) { while (presenter.busy) yield() }
        var received: WatchPlayback? = null
        presenter.play(replacement, this, source) {
            received = it
            true
        }
        withTimeout(2_000L) { while (presenter.busy) yield() }

        assertEquals(
            WatchPlayback(
                media,
                WatchSelection(title, rule.id, match.source, replacement),
                23_000,
                listOf(replacement),
                startPlaying = false,
            ),
            received,
        )
    }
}
