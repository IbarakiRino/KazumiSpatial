package com.example.kazumispatial.p66caffa2.content

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.kazumispatial.p66caffa2.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal enum class WatchStep { Matches, Episodes }
internal enum class WatchSearchStatus { Pending, Complete, Failed, TimedOut, Cancelled, VerificationRequired }
internal class WatchSourceTimeout : Exception()
internal class WatchSourceVerificationRequired : Exception()

internal data class WatchSourceGroup(
    val rule: WatchRule,
    val status: WatchSearchStatus = WatchSearchStatus.Pending,
    val matches: List<WatchMatch> = emptyList(),
)

internal class WatchPresenter(
    private val request: WatchRequest,
    initialRuleIds: Set<String>? = null,
) {
    val independentSearch = request.subject == null

    var step by mutableStateOf(WatchStep.Matches)
        private set
    var rules by mutableStateOf<List<WatchRule>?>(null)
        private set
    var selectedRuleIds by mutableStateOf(if (independentSearch) initialRuleIds else null)
        private set
    val enabledRules: List<WatchRule> get() = rules.orEmpty().filter(WatchRule::enabled)
    val searchRules: List<WatchRule>
        get() {
            val selected = selectedRuleIds
            return enabledRules.filter { selected == null || it.id in selected }
        }
    var groups by mutableStateOf<List<WatchSourceGroup>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var rule by mutableStateOf<WatchRule?>(null)
        private set
    var query by mutableStateOf(request.initialQuery ?: request.follow?.match?.title ?: request.subject?.displayTitle.orEmpty())
    var match by mutableStateOf<WatchMatch?>(null)
        private set
    var episodes by mutableStateOf<List<WatchEpisode>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    @get:StringRes
    var error by mutableIntStateOf(0)
        private set

    private var job: Job? = null
    private var searchJob: Job? = null
    private var searchedQuery = ""

    fun back() {
        cancelRequest()
        step = WatchStep.Matches
    }

    fun loadRules(scope: CoroutineScope, source: CatalogDataSource) {
        runRequest(scope, R.string.watch_rules_failed, source::rules) {
            rules = it
            val follow = request.follow
            if (follow != null) {
                val savedRule = enabledRules.firstOrNull { rule -> rule.id == follow.ruleId }
                if (savedRule == null) {
                    error = R.string.watch_follow_rule_unavailable
                } else {
                    chooseMatch(savedRule, follow.match, scope, source)
                }
            } else if (shouldSearchAfterLoadingRules()) {
                search(scope, source)
            }
        }
    }

    fun importRules(input: String, scope: CoroutineScope, source: CatalogDataSource, onImported: () -> Unit) {
        if (input.isBlank()) return
        runRequest(scope, R.string.watch_import_failed, { source.importRules(input) }) {
            rules = it
            onImported()
            if (shouldSearchAfterLoadingRules()) search(scope, source)
        }
    }

    private fun shouldSearchAfterLoadingRules() =
        !independentSearch || request.sourceSwitch != null || searchedQuery.isNotEmpty()

    fun selectSearchRules(ids: Set<String>?, scope: CoroutineScope, source: CatalogDataSource) {
        if (!independentSearch || selectedRuleIds == ids) return
        selectedRuleIds = ids
        if (searchedQuery.isNotEmpty() && searchedQuery == query.trim()) {
            search(scope, source)
        } else {
            cancelSearch()
            searchedQuery = ""
            groups = emptyList()
        }
    }

    fun search(scope: CoroutineScope, source: CatalogDataSource) {
        val term = query.trim()
        if (term.isEmpty()) return
        val selected = searchRules
        error = 0
        cancelSearch()
        searchedQuery = term
        groups = selected.map { WatchSourceGroup(it) }
        if (selected.isNotEmpty()) startSearch(selected, term, scope, source)
    }

    fun retryRule(selected: WatchRule, scope: CoroutineScope, source: CatalogDataSource) {
        if (searching || searchedQuery.isEmpty() || groups.none { it.rule.id == selected.id }) return
        updateGroup(WatchSourceGroup(selected))
        startSearch(listOf(selected), searchedQuery, scope, source)
    }

    private fun startSearch(
        selected: List<WatchRule>,
        keyword: String,
        scope: CoroutineScope,
        source: CatalogDataSource,
    ) {
        searching = true
        searchJob = scope.launch {
            try {
                val slots = Semaphore(4)
                coroutineScope {
                    selected.forEach { selectedRule ->
                        launch {
                            slots.withPermit {
                                val result = searchRule(selectedRule, keyword, source)
                                ensureActive()
                                updateGroup(result)
                            }
                        }
                    }
                }
            } finally {
                if (currentCoroutineContext().isActive) searching = false
            }
        }
    }

    private suspend fun searchRule(
        selectedRule: WatchRule,
        keyword: String,
        source: CatalogDataSource,
    ): WatchSourceGroup = try {
        val matches = source.searchRule(selectedRule.id, keyword).distinctBy(WatchMatch::source)
        WatchSourceGroup(selectedRule, WatchSearchStatus.Complete, matches)
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        val status = when (failure) {
            is WatchSourceTimeout, is TimeoutCancellationException -> WatchSearchStatus.TimedOut
            is WatchSourceVerificationRequired -> WatchSearchStatus.VerificationRequired
            else -> WatchSearchStatus.Failed
        }
        PlaybackDiagnostics.ruleResolutionError(RuleResolutionStage.Search, status == WatchSearchStatus.TimedOut)
        WatchSourceGroup(selectedRule, status)
    }

    private fun updateGroup(result: WatchSourceGroup) {
        groups = groups.map { if (it.rule.id == result.rule.id) result else it }
    }

    fun cancelSearch() {
        searchJob?.cancel()
        searching = false
        groups = groups.map { group ->
            if (group.status == WatchSearchStatus.Pending) group.copy(status = WatchSearchStatus.Cancelled) else group
        }
    }

    fun chooseMatch(selectedRule: WatchRule, selected: WatchMatch, scope: CoroutineScope, source: CatalogDataSource) {
        rule = selectedRule
        match = selected
        step = WatchStep.Episodes
        episodes = null
        runRequest(scope, R.string.watch_episodes_failed, { source.ruleEpisodes(selectedRule.id, selected.source) }, RuleResolutionStage.EpisodeList) {
            episodes = it
        }
    }

    fun play(
        episode: WatchEpisode,
        scope: CoroutineScope,
        source: CatalogDataSource,
        awaitSavedProgress: suspend () -> Unit = {},
        forceKeepPosition: Boolean = false,
        onPlay: (WatchPlayback) -> Boolean,
    ) {
        val selectedRule = rule ?: return
        val selectedMatch = match ?: return
        val selection = WatchSelection(
            request.subject,
            selectedRule.id,
            selectedMatch.source,
            episode,
            request.subject?.displayTitle ?: selectedMatch.title,
        )
        runRequest(scope, R.string.watch_media_unavailable, {
            val media = source.resolveRuleEpisode(selectedRule.id, episode.url)
            val keepPosition = sourceSwitchPosition(request.sourceSwitch, selection, forceKeepPosition)
            val startPosition = keepPosition ?: if (selection.subject == null) 0L else {
                try {
                    awaitSavedProgress()
                    source.savedPosition(selection)
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    0L
                }
            }
            WatchPlayback(media, selection, startPosition, episodes.orEmpty(), request.sourceSwitch?.playing ?: true)
        }, RuleResolutionStage.Media) { playback ->
            if (!onPlay(playback)) {
                error = R.string.watch_media_unavailable
                PlaybackDiagnostics.ruleResolutionError(RuleResolutionStage.Media, timedOut = false)
            }
        }
    }

    fun cancelRequest() {
        job?.cancel()
        busy = false
        error = 0
    }

    private fun <T> runRequest(
        scope: CoroutineScope,
        @StringRes errorMessage: Int,
        request: suspend () -> T,
        diagnosticStage: RuleResolutionStage? = null,
        onResult: (T) -> Unit,
    ) {
        cancelRequest()
        busy = true
        job = scope.launch {
            try {
                val result = request()
                ensureActive()
                onResult(result)
            } catch (failure: Exception) {
                ensureActive()
                val timedOut = failure is TimeoutCancellationException || failure is WatchSourceTimeout
                if (diagnosticStage != null) PlaybackDiagnostics.ruleResolutionError(diagnosticStage, timedOut)
                error = if (timedOut) R.string.watch_source_timeout else errorMessage
            } finally {
                ensureActive()
                busy = false
            }
        }
    }
}

internal fun sourceSwitchPosition(
    transition: WatchSourceSwitch?,
    target: WatchSelection,
    forceKeepPosition: Boolean,
): Long? {
    if (transition == null || transition.positionMs < 0) return null
    val previousSelection = transition.previous
    if (previousSelection.subject?.id != target.subject?.id) return null
    if (forceKeepPosition) return transition.positionMs

    val previous = previousSelection.episode
    val next = target.episode
    if (previous.url.isNotBlank() && previous.url == next.url) return transition.positionMs
    if (target.subject == null && (previousSelection.ruleId != target.ruleId || previousSelection.source != target.source)) {
        return null
    }
    val matchingLabel = previous.number == next.number &&
        previous.title.isNotBlank() && previous.title.trim().equals(next.title.trim(), ignoreCase = true)
    return transition.positionMs.takeIf { matchingLabel }
}
