package com.example.kazumispatial.p66caffa2.content

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal enum class CatalogSection { Discover, Search, Schedule, Collection }

internal sealed interface LibraryResult<out T> {
    data object Idle : LibraryResult<Nothing>
    data object Loading : LibraryResult<Nothing>
    data object Failed : LibraryResult<Nothing>
    data class Ready<T>(val data: T) : LibraryResult<T>
}

internal data class DiscoverPageState(
    val entries: List<CatalogSubject> = emptyList(),
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val hasMore: Boolean = false,
    val fromCache: Boolean = false,
    val retryRefresh: Boolean = true,
)

internal class CatalogLibraryPresenter(weekday: Long) {
    var section by mutableStateOf(CatalogSection.Discover)
    var selectedDay by mutableLongStateOf(weekday)
    var collectionFilter by mutableStateOf<Long?>(null)

    var discovery by mutableStateOf(DiscoverPageState())
        private set
    var schedule by mutableStateOf<LibraryResult<List<ScheduleDay>>>(LibraryResult.Idle)
        private set
    var collection by mutableStateOf<LibraryResult<List<CatalogCollectionEntry>>>(LibraryResult.Idle)
        private set
    var showSourceFollows by mutableStateOf(false)
    var continueWatching by mutableStateOf<List<WatchHistoryEntry>>(emptyList())
        private set
    var status by mutableStateOf<LibraryResult<Long>>(LibraryResult.Idle)
        private set
    var savingStatus by mutableStateOf(false)
        private set
    var statusSaveFailed by mutableStateOf(false)
        private set

    private var nextDiscoverOffset = 0L
    private var statusSubjectId: Long? = null
    private var discoveryJob: Job? = null
    private var historyJob: Job? = null
    private var scheduleJob: Job? = null
    private var collectionJob: Job? = null
    private var statusJob: Job? = null
    private var saveStatusJob: Job? = null

    fun discover(scope: CoroutineScope, source: CatalogDataSource, refresh: Boolean, cache: DiscoverCache? = null) {
        if (discovery.loading || !refresh && !discovery.hasMore) return
        val offset = if (refresh) 0L else nextDiscoverOffset
        discovery = discovery.copy(loading = true, failed = false)
        discoveryJob = scope.launch {
            try {
                if (refresh && !discovery.loaded && discovery.entries.isEmpty()) {
                    val cached = cache?.load().orEmpty()
                    ensureActive()
                    if (cached.isNotEmpty()) discovery = discovery.copy(entries = cached, fromCache = true)
                }
                val page = source.discover(offset)
                ensureActive()
                val entries = if (refresh) page else discovery.entries + page
                nextDiscoverOffset = offset + DISCOVER_PAGE_SIZE
                discovery = DiscoverPageState(
                    entries = entries.distinctBy(CatalogSubject::id),
                    loaded = true,
                    hasMore = page.size >= DISCOVER_PAGE_SIZE,
                )
                if (refresh) cache?.save(page)
            } catch (_: Exception) {
                ensureActive()
                discovery = discovery.copy(loading = false, failed = true, retryRefresh = refresh)
            }
        }
    }

    fun loadContinueWatching(scope: CoroutineScope, source: CatalogDataSource, awaitSavedProgress: suspend () -> Unit) {
        historyJob?.cancel()
        historyJob = scope.launch {
            continueWatching = try {
                awaitSavedProgress()
                source.history().also { ensureActive() }
                    .sortedByDescending(WatchHistoryEntry::updatedAtMs)
                    .filter { it.positionMs > 0 }
                    .distinctBy { it.subject.id }
                    .take(3)
            } catch (_: Exception) {
                ensureActive()
                emptyList()
            }
        }
    }

    fun loadSchedule(scope: CoroutineScope, source: CatalogDataSource) {
        if (scheduleJob?.isActive == true) return
        schedule = LibraryResult.Loading
        scheduleJob = scope.launch {
            try {
                val days = source.weeklySchedule()
                ensureActive()
                schedule = LibraryResult.Ready(days)
            } catch (_: Exception) {
                ensureActive()
                schedule = LibraryResult.Failed
            }
        }
    }

    fun loadCollections(scope: CoroutineScope, source: CatalogDataSource) {
        collectionJob?.cancel()
        if (collection !is LibraryResult.Ready) collection = LibraryResult.Loading
        collectionJob = scope.launch {
            try {
                val entries = source.collections()
                ensureActive()
                collection = LibraryResult.Ready(entries.sortedByDescending(CatalogCollectionEntry::updatedAtMs))
            } catch (_: Exception) {
                ensureActive()
                collection = LibraryResult.Failed
            }
        }
    }

    fun loadStatus(subjectId: Long?, scope: CoroutineScope, source: CatalogDataSource) {
        statusJob?.cancel()
        statusSubjectId = subjectId
        statusSaveFailed = false
        if (subjectId == null) {
            status = LibraryResult.Idle
            return
        }
        status = LibraryResult.Loading
        statusJob = scope.launch {
            try {
                val result = source.collectionStatus(subjectId)
                ensureActive()
                status = LibraryResult.Ready(result)
            } catch (_: Exception) {
                ensureActive()
                status = LibraryResult.Failed
            }
        }
    }

    fun setStatus(subject: CatalogSubject, next: Long, scope: CoroutineScope, source: CatalogDataSource) {
        if (savingStatus || subject.id != statusSubjectId) return
        savingStatus = true
        statusSaveFailed = false
        saveStatusJob = scope.launch {
            try {
                val saved = source.setCollectionStatus(subject, next)
                ensureActive()
                if (statusSubjectId == subject.id) {
                    statusJob?.cancel()
                    status = LibraryResult.Ready(saved)
                }
                if (collection != LibraryResult.Idle) loadCollections(scope, source)
            } catch (_: Exception) {
                ensureActive()
                if (statusSubjectId == subject.id) statusSaveFailed = true
            } finally {
                ensureActive()
                savingStatus = false
            }
        }
    }

    fun stopRequests() {
        discoveryJob?.cancel()
        historyJob?.cancel()
        scheduleJob?.cancel()
        collectionJob?.cancel()
        statusJob?.cancel()
        saveStatusJob?.cancel()
        if (discovery.loading) discovery = discovery.copy(loading = false)
        if (schedule == LibraryResult.Loading) schedule = LibraryResult.Idle
        if (collection == LibraryResult.Loading || savingStatus) collection = LibraryResult.Idle
        if (status == LibraryResult.Loading) status = LibraryResult.Idle
        savingStatus = false
    }

    private companion object {
        const val DISCOVER_PAGE_SIZE = 24
    }
}
