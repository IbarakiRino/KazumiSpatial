package com.example.kazumispatial.p66caffa2.content

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal interface CatalogDataSource : AutoCloseable {
    suspend fun localStorageReadyAtMs(): Long? = null
    suspend fun search(query: String): List<CatalogSubject>
    suspend fun discover(offset: Long): List<CatalogSubject>
    suspend fun weeklySchedule(): List<ScheduleDay>
    suspend fun collections(): List<CatalogCollectionEntry>
    suspend fun collectionStatus(subjectId: Long): Long
    suspend fun setCollectionStatus(subject: CatalogSubject, status: Long): Long
    suspend fun subject(id: Long): CatalogSubject
    suspend fun episodes(subjectId: Long): List<CatalogEpisode>
    suspend fun rules(): List<WatchRule>
    suspend fun importRules(input: String): List<WatchRule>
    suspend fun importBuiltInRules(inputs: Map<String, String>): List<WatchRule>
    suspend fun importRuleBackup(input: String): List<WatchRule>
    suspend fun exportRules(): String
    suspend fun ruleDefinition(ruleId: String): String
    suspend fun updateRuleDefinition(ruleId: String, input: String): List<WatchRule>
    suspend fun testRuleSearch(ruleId: String, input: String, query: String): WatchRuleSearchDiagnostic
    suspend fun searchRule(ruleId: String, query: String): List<WatchMatch>
    suspend fun ruleEpisodes(ruleId: String, source: String): List<WatchEpisode>
    suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia
    suspend fun history(): List<WatchHistoryEntry>
    suspend fun removeHistory(ruleId: String, subjectId: Long): List<WatchHistoryEntry>
    suspend fun savedPosition(selection: WatchSelection): Long
    suspend fun saveProgress(selection: WatchSelection, positionMs: Long, durationMs: Long)
    suspend fun suggestDanmakuEpisodes(subjectId: Long): List<DanmakuEpisode>
    suspend fun searchDanmakuAnime(query: String): DanmakuAnimeResults
    suspend fun listDanmakuEpisodes(animeId: Long): List<DanmakuEpisode>
    suspend fun loadDanmaku(episodeId: Long): List<DanmakuCue>
    suspend fun playerPreferences(): PlayerPreferences
    suspend fun setPlayerPreference(preference: PlayerPreference, enabled: Boolean): PlayerPreferences
    suspend fun setRuleEnabled(ruleId: String, enabled: Boolean): List<WatchRule>
    suspend fun setRulesEnabled(ruleIds: List<String>, enabled: Boolean): List<WatchRule>
    suspend fun removeRule(ruleId: String): List<WatchRule>
}

internal data class CatalogSubject(
    val id: Long,
    val title: String,
    val localizedTitle: String,
    val summary: String,
    val coverUrl: String?,
) {
    val displayTitle: String get() = localizedTitle.ifBlank { title }
}

internal data class ScheduleDay(val weekday: Long, val subjects: List<CatalogSubject>)

internal data class CatalogCollectionEntry(val subject: CatalogSubject, val status: Long, val updatedAtMs: Long)

internal sealed interface CatalogSearch {
    data object Idle : CatalogSearch
    data object Loading : CatalogSearch
    data object Failed : CatalogSearch
    data class Results(val subjects: List<CatalogSubject>) : CatalogSearch
}

internal sealed interface CatalogDetails {
    data object Idle : CatalogDetails
    data class Loading(val preview: CatalogSubject) : CatalogDetails
    data class Failed(val preview: CatalogSubject) : CatalogDetails
    data class Ready(val subject: CatalogSubject) : CatalogDetails

    fun selection(): CatalogSubject? = when (this) {
        Idle -> null
        is Loading -> preview
        is Failed -> preview
        is Ready -> subject
    }
}

internal sealed interface CatalogEpisodes {
    data object Idle : CatalogEpisodes
    data object Loading : CatalogEpisodes
    data object Failed : CatalogEpisodes
    data class Ready(val entries: List<CatalogEpisode>) : CatalogEpisodes
}

internal class CatalogPresenter {
    var query by mutableStateOf("")
        private set
    var search by mutableStateOf<CatalogSearch>(CatalogSearch.Idle)
        private set
    var details by mutableStateOf<CatalogDetails>(CatalogDetails.Idle)
        private set
    var episodes by mutableStateOf<CatalogEpisodes>(CatalogEpisodes.Idle)
        private set

    private var searchJob: Job? = null
    private var detailsJob: Job? = null
    private var episodesJob: Job? = null

    fun editQuery(value: String) {
        if (value == query) return
        query = value
        searchJob?.cancel()
        search = CatalogSearch.Idle
        clearDetails()
    }

    fun submit(scope: CoroutineScope, source: CatalogDataSource) {
        val term = query.trim()
        if (term.isEmpty() || search == CatalogSearch.Loading) return
        clearDetails()
        search = CatalogSearch.Loading
        searchJob = scope.launch {
            try {
                val subjects = source.search(term)
                ensureActive()
                search = CatalogSearch.Results(subjects.distinctBy(CatalogSubject::id))
            } catch (_: Exception) {
                ensureActive()
                search = CatalogSearch.Failed
            }
        }
    }

    fun select(preview: CatalogSubject, scope: CoroutineScope, source: CatalogDataSource) {
        clearDetails()
        details = CatalogDetails.Loading(preview)
        detailsJob = scope.launch {
            try {
                val subject = source.subject(preview.id)
                ensureActive()
                details = CatalogDetails.Ready(subject)
                loadEpisodes(subject.id, scope, source)
            } catch (_: Exception) {
                ensureActive()
                details = CatalogDetails.Failed(preview)
            }
        }
    }

    fun loadEpisodes(subjectId: Long, scope: CoroutineScope, source: CatalogDataSource) {
        episodesJob?.cancel()
        episodes = CatalogEpisodes.Loading
        episodesJob = scope.launch {
            try {
                val entries = source.episodes(subjectId)
                ensureActive()
                episodes = CatalogEpisodes.Ready(entries.distinctBy(CatalogEpisode::id))
            } catch (_: Exception) {
                ensureActive()
                episodes = CatalogEpisodes.Failed
            }
        }
    }

    fun clearDetails() {
        detailsJob?.cancel()
        episodesJob?.cancel()
        episodes = CatalogEpisodes.Idle
        details = CatalogDetails.Idle
    }

    fun stopRequests() {
        searchJob?.cancel()
        detailsJob?.cancel()
        episodesJob?.cancel()
        if (episodes == CatalogEpisodes.Loading) episodes = CatalogEpisodes.Idle
        if (search == CatalogSearch.Loading) search = CatalogSearch.Idle
        if (details is CatalogDetails.Loading) details = CatalogDetails.Idle
    }
}
