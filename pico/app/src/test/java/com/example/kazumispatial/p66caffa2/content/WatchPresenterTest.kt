package com.example.kazumispatial.p66caffa2.content

import com.example.kazumispatial.p66caffa2.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchPresenterTest {
    private val subject = CatalogSubject(253, "Cowboy Bebop", "星际牛仔", "", null)
    private val rule = WatchRule("fixture", "Fixture")
    private val match = WatchMatch("Playback sample", "/episodes")
    private val episode = WatchEpisode("Road 2", "03", "https://fixture.example/three.m3u8")
    private val playable = WatchMedia(episode.url, true, null, null)

    @Test
    fun sourceSearchWaitsForSubmissionAndQueriesOnlySelectedEnabledRules() = runBlocking {
        val other = WatchRule("other", "Other")
        val disabled = WatchRule("disabled", "Disabled", enabled = false)
        val presenter = WatchPresenter(WatchRequest(initialQuery = "  Only on a source  "), setOf(rule.id, disabled.id))
        val searches = mutableListOf<Pair<String, String>>()
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(rule, other, disabled)
            override suspend fun searchRule(ruleId: String, query: String): List<WatchMatch> {
                searches += ruleId to query
                return listOf(match)
            }
        }

        presenter.loadRules(this, source)
        awaitState { !presenter.busy }
        assertTrue(searches.isEmpty())
        presenter.search(this, source)
        awaitState { !presenter.searching }
        assertEquals(listOf(rule.id to "Only on a source"), searches)

        presenter.selectSearchRules(emptySet(), this, source)
        assertTrue(presenter.groups.isEmpty())
        assertEquals(1, searches.size)
        presenter.selectSearchRules(null, this, source)
        awaitState { !presenter.searching }
        assertEquals(listOf(rule.id, other.id), presenter.groups.map { it.rule.id })
        assertEquals(setOf(rule.id, other.id), searches.drop(1).map { it.first }.toSet())
        assertEquals(3, searches.size)
    }

    @Test
    fun followedResultOpensTheSavedRuleAndPlaysWithoutReadingBangumiHistory() = runBlocking {
        val follow = SourceFollow(rule.id, rule.name, match)
        val presenter = WatchPresenter(WatchRequest(follow = follow), initialRuleIds = emptySet())
        var chosen: WatchPlayback? = null
        var bookmarkReads = 0
        var historyWaits = 0
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(rule)
            override suspend fun ruleEpisodes(ruleId: String, source: String): List<WatchEpisode> {
                assertEquals(follow.ruleId, ruleId)
                assertEquals(follow.match.source, source)
                return listOf(episode)
            }
            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String) = playable
            override suspend fun savedPosition(selection: WatchSelection): Long {
                bookmarkReads++
                return 50_000L
            }
        }

        presenter.loadRules(this, source)
        awaitState { presenter.episodes != null && !presenter.busy }
        assertEquals(WatchStep.Episodes, presenter.step)
        assertTrue(presenter.groups.isEmpty())
        presenter.play(episode, this, source, awaitSavedProgress = { historyWaits++ }) {
            chosen = it
            true
        }
        awaitState { !presenter.busy }

        val selection = WatchSelection(null, rule.id, match.source, episode, match.title)
        assertEquals(WatchPlayback(playable, selection, 0L, listOf(episode)), chosen)
        assertEquals(0, bookmarkReads)
        assertEquals(0, historyWaits)
    }

    @Test
    fun disabledFollowedRuleLeavesTheTitleAvailableForSearch() = runBlocking {
        val presenter = WatchPresenter(WatchRequest(follow = SourceFollow(rule.id, rule.name, match)))
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(rule.copy(enabled = false))
        }

        presenter.loadRules(this, source)
        awaitState { !presenter.busy }
        assertEquals(WatchStep.Matches, presenter.step)
        assertEquals(match.title, presenter.query)
        assertEquals(R.string.watch_follow_rule_unavailable, presenter.error)
        assertNull(presenter.episodes)
    }

    @Test
    fun automaticallySearchesAndPlaysOnlyTheExplicitlySelectedEpisode() = runBlocking {
        val presenter = WatchPresenter(WatchRequest(subject, CatalogEpisode(99, "02", "Two")))
        var selected: WatchPlayback? = null
        val identity = WatchSelection(subject, rule.id, match.source, episode)
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(rule)
            override suspend fun searchRule(ruleId: String, query: String): List<WatchMatch> {
                assertEquals(rule.id, ruleId)
                assertEquals("星际牛仔", query)
                return listOf(match, match.copy(title = "Duplicate path"))
            }
            override suspend fun ruleEpisodes(ruleId: String, source: String): List<WatchEpisode> {
                assertEquals(rule.id, ruleId)
                assertEquals(match.source, source)
                return listOf(episode)
            }
            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia {
                assertEquals(rule.id, ruleId)
                assertEquals(episode.url, episodeUrl)
                return playable
            }

            override suspend fun savedPosition(selection: WatchSelection): Long {
                assertEquals(identity, selection)
                return 65_000L
            }
        }

        presenter.loadRules(this, source)
        awaitState { presenter.groups.singleOrNull()?.status == WatchSearchStatus.Complete }
        assertEquals(listOf(match), presenter.groups.single().matches)
        assertNull(selected)
        presenter.chooseMatch(rule, match, this, source)
        awaitState { !presenter.busy }
        assertEquals(listOf(episode), presenter.episodes)
        assertNull(selected)

        presenter.play(episode, this, source) { playback ->
            selected = playback
            true
        }
        awaitState { !presenter.busy }
        assertEquals(WatchPlayback(playable, identity, 65_000L, listOf(episode)), selected)
    }

    @Test
    fun returningFromEpisodesDiscardsAnInFlightPlaybackResult() = runBlocking {
        val presenter = WatchPresenter(WatchRequest(subject, null))
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var opened = false
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(rule)
            override suspend fun searchRule(ruleId: String, query: String) = listOf(match)
            override suspend fun ruleEpisodes(ruleId: String, source: String) = listOf(episode)
            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia {
                started.complete(Unit)
                withContext(NonCancellable) { finish.await() }
                return playable
            }
        }
        presenter.loadRules(this, source)
        awaitState { presenter.groups.singleOrNull()?.status == WatchSearchStatus.Complete }
        presenter.chooseMatch(rule, match, this, source)
        awaitState { !presenter.busy }
        presenter.play(episode, this, source) {
            opened = true
            true
        }

        try {
            withTimeout(2_000L) { started.await() }
            presenter.back()
        } finally {
            finish.complete(Unit)
        }
        yield()
        assertEquals(WatchStep.Matches, presenter.step)
        assertEquals(listOf(match), presenter.groups.single().matches)
        assertFalse(presenter.busy)
        assertFalse(opened)
    }

    @Test
    fun reportsAnUnsupportedMediaResultWithoutLeavingTheEpisodeList() = runBlocking {
        val presenter = WatchPresenter(WatchRequest(subject, null))
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(rule)
            override suspend fun searchRule(ruleId: String, query: String) = listOf(match)
            override suspend fun ruleEpisodes(ruleId: String, source: String) = listOf(episode)
            override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String) = playable
        }

        presenter.loadRules(this, source)
        awaitState { presenter.groups.singleOrNull()?.status == WatchSearchStatus.Complete }
        presenter.chooseMatch(rule, match, this, source)
        awaitState { !presenter.busy }
        presenter.play(episode, this, source) { false }
        awaitState { !presenter.busy }

        assertEquals(WatchStep.Episodes, presenter.step)
        assertEquals(R.string.watch_media_unavailable, presenter.error)
        assertFalse(presenter.busy)
    }

    @Test
    fun startsEnabledSearchesTogetherAndPublishesEarlyResultsWhileOtherRulesArePending() = runBlocking {
        val presenter = WatchPresenter(WatchRequest(subject, null))
        val slowRule = WatchRule("slow", "Slow")
        val disabledRule = WatchRule("disabled", "Disabled", enabled = false)
        val gates = mapOf(rule.id to CompletableDeferred<Unit>(), slowRule.id to CompletableDeferred<Unit>())
        val started = mutableSetOf<String>()
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(slowRule, disabledRule, rule)
            override suspend fun searchRule(ruleId: String, query: String): List<WatchMatch> {
                started += ruleId
                gates.getValue(ruleId).await()
                return listOf(match)
            }

            override suspend fun ruleEpisodes(ruleId: String, source: String): List<WatchEpisode> {
                assertEquals(rule.id, ruleId)
                assertEquals(match.source, source)
                return listOf(episode)
            }
        }

        presenter.loadRules(this, source)
        try {
            awaitState { started == gates.keys }
            gates.getValue(rule.id).complete(Unit)
            awaitState { presenter.groupFor(rule).status == WatchSearchStatus.Complete }
            assertEquals(listOf(match), presenter.groupFor(rule).matches)
            assertEquals(WatchSearchStatus.Pending, presenter.groupFor(slowRule).status)
            assertTrue(presenter.searching)
            assertFalse(presenter.busy)
            assertEquals(gates.keys, presenter.groups.map { it.rule.id }.toSet())

            presenter.chooseMatch(rule, match, this, source)
            awaitState { !presenter.busy }
            assertEquals(listOf(episode), presenter.episodes)
        } finally {
            gates.values.forEach { it.complete(Unit) }
        }
    }

    @Test
    fun sourceFailuresLeaveOtherMatchesAvailable() = runBlocking {
        val presenter = WatchPresenter(WatchRequest(subject, null))
        val timeoutRule = WatchRule("timeout", "Timeout")
        val failedRule = WatchRule("failed", "Failed")
        val emptyRule = WatchRule("empty", "Empty")
        val gatedRule = WatchRule("gated", "Requires verification")
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(timeoutRule, failedRule, emptyRule, gatedRule, rule)
            override suspend fun searchRule(ruleId: String, query: String): List<WatchMatch> = when (ruleId) {
                timeoutRule.id -> withTimeout(0L) { error("A timed-out source does not start") }
                failedRule.id -> error("Source unavailable")
                emptyRule.id -> emptyList()
                gatedRule.id -> throw WatchSourceVerificationRequired()
                else -> listOf(match)
            }
        }

        presenter.loadRules(this, source)
        awaitState { presenter.groups.size == 5 && !presenter.searching }

        assertEquals(WatchSearchStatus.TimedOut, presenter.groupFor(timeoutRule).status)
        assertEquals(WatchSearchStatus.Failed, presenter.groupFor(failedRule).status)
        assertEquals(WatchSearchStatus.Complete, presenter.groupFor(emptyRule).status)
        assertTrue(presenter.groupFor(emptyRule).matches.isEmpty())
        assertEquals(WatchSearchStatus.VerificationRequired, presenter.groupFor(gatedRule).status)
        assertEquals(listOf(match), presenter.groupFor(rule).matches)
        assertEquals(WatchStep.Matches, presenter.step)
        assertEquals(0, presenter.error)
        assertFalse(presenter.busy)
    }

    @Test
    fun cancellingRetainsCompletedMatchesAndLateResultsCannotOverwriteANewSearch() = runBlocking {
        val presenter = WatchPresenter(WatchRequest(subject, null))
        val slowRule = WatchRule("slow", "Slow")
        val slowStarted = CompletableDeferred<Unit>()
        val releaseOldResult = CompletableDeferred<Unit>()
        val oldResultReady = CompletableDeferred<Unit>()
        val staleMatch = match.copy(title = "Stale result", source = "/stale")
        val freshMatch = match.copy(title = "Fresh result", source = "/fresh")
        val source = object : CatalogDataSourceStub() {
            override suspend fun rules() = listOf(rule, slowRule)
            override suspend fun searchRule(ruleId: String, query: String): List<WatchMatch> = when {
                query == "New keyword" -> listOf(freshMatch)
                ruleId == slowRule.id -> {
                    slowStarted.complete(Unit)
                    withContext(NonCancellable) {
                        releaseOldResult.await()
                        oldResultReady.complete(Unit)
                        listOf(staleMatch)
                    }
                }
                else -> listOf(match)
            }
        }

        presenter.loadRules(this, source)
        try {
            withTimeout(2_000L) { slowStarted.await() }
            awaitState { presenter.groupFor(rule).status == WatchSearchStatus.Complete }
            presenter.cancelSearch()

            assertFalse(presenter.searching)
            assertEquals(listOf(match), presenter.groupFor(rule).matches)
            assertEquals(WatchSearchStatus.Cancelled, presenter.groupFor(slowRule).status)

            presenter.query = "New keyword"
            presenter.search(this, source)
            awaitState {
                !presenter.searching && presenter.groups.size == 2 && presenter.groups.all { it.matches == listOf(freshMatch) }
            }
        } finally {
            releaseOldResult.complete(Unit)
        }
        withTimeout(2_000L) { oldResultReady.await() }
        yield()

        assertEquals(listOf(freshMatch), presenter.groupFor(slowRule).matches)
        assertFalse(presenter.searching)
    }

    private fun WatchPresenter.groupFor(rule: WatchRule) = groups.single { it.rule.id == rule.id }

    private suspend fun awaitState(condition: () -> Boolean) {
        withTimeout(2_000L) {
            while (!condition()) yield()
        }
    }
}
