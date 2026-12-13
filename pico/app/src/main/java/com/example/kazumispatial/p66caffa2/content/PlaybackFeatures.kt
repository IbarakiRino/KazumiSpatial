package com.example.kazumispatial.p66caffa2.content

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.example.kazumispatial.p66caffa2.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private const val HISTORY_CHECKPOINT_MS = 5_000L

internal class PlaybackFeatures {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var active by mutableStateOf<Recording?>(null)
    private var samplePreview by mutableStateOf(false)
    private var danmakuJob: Job? = null
    private var lastHistoryWrite: Job? = null
    private var episodeChangeJob: Job? = null
    private var endObserver: Job? = null
    private var sourcePickerOpen = false
    private var episodePickerPending = false

    var danmaku by mutableStateOf<List<DanmakuCue>>(emptyList())
        private set
    var danmakuEnabled by mutableStateOf(false)
        private set
    var danmakuLoading by mutableStateOf(false)
        private set
    @get:StringRes
    var danmakuMessage by mutableIntStateOf(0)
        private set
    var danmakuMatch by mutableStateOf<DanmakuMatchState?>(null)
        private set
    val canShowDanmaku: Boolean get() = samplePreview || active != null
    val canChangeDanmakuMatch: Boolean get() = active != null && danmakuEnabled && !danmakuLoading
    val currentSelection: WatchSelection? get() = active?.selection
    val canPreviousEpisode: Boolean get() = active?.adjacent(-1L) != null
    val canNextEpisode: Boolean get() = active?.adjacent(1L) != null
    val hasEpisodeNavigation: Boolean get() = canPreviousEpisode || canNextEpisode
    val playableEpisodes: List<WatchEpisode> get() = active?.availableEpisodes.orEmpty()
    var episodePickerOpen by mutableStateOf(false)
        private set
    var changingEpisode by mutableStateOf(false)
        private set
    @get:StringRes
    var episodeChangeMessage by mutableIntStateOf(0)
        private set

    fun startPlayback(
        playback: WatchPlayback,
        session: PlaybackSession,
        createSource: () -> CatalogDataSource?,
        episodeTitle: (WatchSelection) -> String,
    ) {
        val source = createSource() ?: return
        samplePreview = false
        resetDanmaku()
        val recording = Recording(
            playback.selection,
            playback.availableEpisodes,
            session,
            source,
            createSource,
            episodeTitle,
            scope,
            lastHistoryWrite,
        )
        active = recording
        endObserver = scope.launch {
            snapshotFlow { session.clock.ended }.collect { ended ->
                if (ended && active === recording) changeEpisode(1L, automatic = true)
            }
        }
    }

    fun showSamplePreview() {
        if (samplePreview) return
        finish()
        samplePreview = true
    }

    fun finish() {
        setSourcePickerOpen(false)
        closeRecording()
    }

    fun setSourcePickerOpen(open: Boolean) {
        sourcePickerOpen = open
        if (open) {
            dismissDanmakuMatch()
            dismissEpisodePicker()
        }
        episodeChangeJob?.cancel()
        changingEpisode = false
        episodeChangeMessage = 0
    }

    private fun closeRecording() {
        endObserver?.cancel()
        episodePickerOpen = false
        episodePickerPending = false
        resetDanmaku()
        samplePreview = false
        active?.let { lastHistoryWrite = it.finish() }
        active = null
    }

    suspend fun awaitSavedProgress() {
        lastHistoryWrite?.join()
    }

    fun previousEpisode() = changeEpisode(-1L, automatic = false)

    fun nextEpisode() = changeEpisode(1L, automatic = false)

    fun openEpisodePicker() {
        if (sourcePickerOpen || changingEpisode || playableEpisodes.isEmpty()) return
        dismissDanmakuMatch()
        episodeChangeMessage = 0
        episodePickerOpen = true
    }

    fun dismissEpisodePicker() {
        if (!episodePickerOpen) return
        episodePickerOpen = false
        if (episodePickerPending) {
            episodeChangeJob?.cancel()
            episodePickerPending = false
            changingEpisode = false
        }
        if (!changingEpisode) episodeChangeMessage = 0
    }

    fun chooseEpisode(episode: WatchEpisode) {
        val recording = active ?: return
        if (!episodePickerOpen || episode == recording.selection.episode || episode !in recording.availableEpisodes) return
        requestEpisodeChange(recording, fromPicker = true) {
            resolvePickedPlayback(recording.selection, episode, recording.source)
        }
    }

    private fun changeEpisode(offset: Long, automatic: Boolean) {
        val recording = active ?: return
        if (recording.adjacent(offset) == null) return
        requestEpisodeChange(recording, automatic = automatic) {
            resolveAdjacentPlayback(recording.selection, offset, automatic, recording.source)
        }
    }

    private fun requestEpisodeChange(
        recording: Recording,
        automatic: Boolean = false,
        fromPicker: Boolean = false,
        resolve: suspend () -> WatchPlayback?,
    ) {
        if (sourcePickerOpen || episodeChangeJob?.isActive == true) return
        episodeChangeMessage = 0
        episodePickerPending = fromPicker
        episodeChangeJob = scope.launch {
            try {
                if (automatic && !recording.source.playerPreferences().autoPlayNext) return@launch

                changingEpisode = true
                episodeChangeMessage = if (fromPicker) R.string.episode_picker_loading else R.string.episode_change_loading
                val next = resolve()
                ensureActive()
                if (active !== recording || automatic && !recording.session.clock.ended) {
                    episodeChangeMessage = 0
                    return@launch
                }
                if (next == null) {
                    episodeChangeMessage = R.string.episode_change_failed
                    return@launch
                }

                val keepDanmaku = danmakuEnabled
                val session = recording.session
                val opened = session.openMedia(
                    media = next.media,
                    title = recording.episodeTitle(next.selection),
                    startPositionMs = next.startPositionMs,
                    startPlaying = !fromPicker || session.playRequested || session.clock.ended,
                    beforeReplace = ::closeRecording,
                )
                if (opened) {
                    startPlayback(next, recording.session, recording.createSource, recording.episodeTitle)
                    if (keepDanmaku) toggleDanmaku()
                }
                episodeChangeMessage = if (opened) 0 else R.string.episode_change_failed
            } catch (_: Exception) {
                ensureActive()
                episodeChangeMessage = R.string.episode_change_failed
            } finally {
                ensureActive()
                episodePickerPending = false
                changingEpisode = false
            }
        }
    }

    fun toggleDanmaku() {
        if (!canShowDanmaku || danmakuLoading) return
        if (danmakuMatch != null) {
            dismissDanmakuMatch()
            return
        }
        if (danmakuEnabled) {
            danmakuEnabled = false
            danmakuMessage = 0
            return
        }

        danmakuMessage = 0
        when {
            samplePreview -> {
                danmaku = sampleCues
                danmakuEnabled = true
            }
            danmaku.isNotEmpty() -> danmakuEnabled = true
            else -> openDanmakuMatch()
        }
    }

    fun openDanmakuMatch() {
        val recording = active ?: return
        if (danmakuLoading || sourcePickerOpen) return
        dismissEpisodePicker()
        danmakuMessage = 0
        val subject = recording.selection.subject
        if (subject == null) {
            danmakuJob?.cancel()
            danmakuMatch = DanmakuMatchState(DanmakuMatchPage.Search, recording.selection.title)
            return
        }
        val state = DanmakuMatchState(DanmakuMatchPage.LinkedEpisodes, subject.displayTitle)
        requestDanmakuMatch(state) { state.copy(episodes = suggestDanmakuEpisodes(subject.id)) }
    }

    fun dismissDanmakuMatch() {
        if (danmakuMatch == null) return
        danmakuJob?.cancel()
        danmakuMatch = null
    }

    fun showDanmakuSearch() {
        val state = danmakuMatch ?: return
        danmakuJob?.cancel()
        danmakuMatch = state.copy(
            page = DanmakuMatchPage.Search,
            episodes = emptyList(),
            loading = false,
            message = 0,
        )
    }

    fun editDanmakuQuery(query: String) {
        val state = danmakuMatch ?: return
        if (state.page != DanmakuMatchPage.Search || state.query == query) return
        danmakuJob?.cancel()
        danmakuMatch = state.copy(query = query, searchResults = null, loading = false, message = 0)
    }

    fun searchDanmakuAnime() {
        val state = danmakuMatch ?: return
        if (state.page != DanmakuMatchPage.Search || state.query.isBlank() || state.loading) return
        val search = state.copy(searchResults = null)
        requestDanmakuMatch(search) { search.copy(searchResults = searchDanmakuAnime(search.query)) }
    }

    fun selectDanmakuAnime(anime: DanmakuAnime) {
        val state = danmakuMatch ?: return
        if (state.page != DanmakuMatchPage.Search || anime !in state.searchResults?.animes.orEmpty()) return
        loadDanmakuEpisodes(state, anime)
    }

    private fun loadDanmakuEpisodes(state: DanmakuMatchState, anime: DanmakuAnime) {
        val episodes = state.copy(page = DanmakuMatchPage.AnimeEpisodes(anime), episodes = emptyList())
        requestDanmakuMatch(episodes) { episodes.copy(episodes = listDanmakuEpisodes(anime.id)) }
    }

    fun retryDanmakuMatch() {
        val state = danmakuMatch ?: return
        if (state.loading) return
        when (val page = state.page) {
            DanmakuMatchPage.LinkedEpisodes -> openDanmakuMatch()
            DanmakuMatchPage.Search -> searchDanmakuAnime()
            is DanmakuMatchPage.AnimeEpisodes -> loadDanmakuEpisodes(state, page.anime)
        }
    }

    private fun requestDanmakuMatch(
        state: DanmakuMatchState,
        request: suspend CatalogDataSource.() -> DanmakuMatchState,
    ) {
        val recording = active ?: return
        danmakuJob?.cancel()
        val pending = state.copy(loading = true, message = 0)
        danmakuMatch = pending
        danmakuJob = scope.launch {
            try {
                val result = request(recording.source)
                ensureActive()
                if (active === recording && danmakuMatch === pending) {
                    danmakuMatch = result.copy(loading = false, message = 0)
                }
            } catch (_: DanmakuNotConfiguredException) {
                ensureActive()
                if (active === recording && danmakuMatch === pending) {
                    danmakuMatch = pending.copy(loading = false, message = R.string.danmaku_not_configured)
                }
            } catch (_: Exception) {
                ensureActive()
                if (active === recording && danmakuMatch === pending) {
                    danmakuMatch = pending.copy(loading = false, message = R.string.danmaku_match_failed)
                }
            }
        }
    }

    fun selectDanmakuEpisode(episode: DanmakuEpisode) {
        val recording = active ?: return
        val state = danmakuMatch ?: return
        if (state.loading || episode !in state.episodes) return
        dismissDanmakuMatch()
        danmakuLoading = true
        danmakuMessage = 0
        danmakuJob = scope.launch {
            try {
                val cues = recording.source.loadDanmaku(episode.id)
                ensureActive()
                if (active !== recording) return@launch
                danmaku = cues
                danmakuEnabled = cues.isNotEmpty()
                if (cues.isEmpty()) danmakuMessage = R.string.danmaku_empty
            } catch (_: DanmakuNotConfiguredException) {
                ensureActive()
                if (active === recording) danmakuMessage = R.string.danmaku_not_configured
            } catch (_: Exception) {
                ensureActive()
                if (active === recording) danmakuMessage = R.string.danmaku_load_failed
            } finally {
                ensureActive()
                if (active === recording) danmakuLoading = false
            }
        }
    }

    fun importLocalDanmaku(selection: WatchSelection, readCues: suspend () -> List<DanmakuCue>) {
        val recording = active ?: return
        if (recording.selection != selection || danmakuLoading || sourcePickerOpen) return
        dismissDanmakuMatch()
        danmakuLoading = true
        danmakuMessage = 0
        danmakuJob = scope.launch {
            try {
                val cues = readCues()
                ensureActive()
                if (active !== recording) return@launch
                if (cues.isEmpty()) {
                    danmakuMessage = R.string.danmaku_import_empty
                } else {
                    danmaku = cues
                    danmakuEnabled = true
                }
            } catch (_: LocalDanmakuTooLarge) {
                ensureActive()
                if (active === recording) danmakuMessage = R.string.danmaku_import_too_large
            } catch (_: Exception) {
                ensureActive()
                if (active === recording) danmakuMessage = R.string.danmaku_import_invalid
            } finally {
                ensureActive()
                if (active === recording) danmakuLoading = false
            }
        }
    }

    private fun resetDanmaku() {
        danmakuJob?.cancel()
        danmaku = emptyList()
        danmakuEnabled = false
        danmakuLoading = false
        danmakuMessage = 0
        danmakuMatch = null
    }

    private class Recording(
        val selection: WatchSelection,
        val availableEpisodes: List<WatchEpisode>,
        val session: PlaybackSession,
        val source: CatalogDataSource,
        val createSource: () -> CatalogDataSource?,
        val episodeTitle: (WatchSelection) -> String,
        scope: CoroutineScope,
        previousWrite: Job?,
    ) {
        fun adjacent(offset: Long): WatchEpisode? = adjacentEpisode(selection.episode, availableEpisodes, offset)

        private val checkpoints = HistoryCheckpoints()
        private val writes = Channel<PlaybackClock>(Channel.CONFLATED)

        // Keep the bridge lease until the last checkpoint has been written.
        private val writer = scope.launch {
            try {
                previousWrite?.join()
                for (clock in writes) {
                    try {
                        source.saveProgress(selection, clock.positionMs, clock.durationMs.coerceAtLeast(0L))
                    } catch (_: Exception) {
                        ensureActive()
                        // A local history error must not interrupt playback.
                    }
                }
            } finally {
                source.close()
            }
        }

        private val observation = if (selection.subject != null) {
            scope.launch {
                snapshotFlow { session.clock }.collect { clock ->
                    checkpoints.accept(clock, SystemClock.elapsedRealtime())?.let { writes.trySend(it) }
                }
            }
        } else {
            null
        }

        fun finish(): Job {
            if (observation != null) {
                observation.cancel()
                checkpoints.accept(session.currentClock(), SystemClock.elapsedRealtime(), force = true)
                    ?.let { writes.trySend(it) }
            }
            writes.close()
            return writer
        }
    }

    private companion object {
        val sampleCues = listOf(
            DanmakuCue(1_000, 1, 0xFFFFFFFF, "Far right"),
            DanmakuCue(2_200, 5, 0xFFF8D777, "Far left"),
            DanmakuCue(2_700, 1, 0xFFD9EDFF, "Middle right"),
            DanmakuCue(3_000, 1, 0xFFFFB3D8, "Middle left"),
            DanmakuCue(3_400, 4, 0xFFD9EDFF, "Near right"),
            DanmakuCue(3_650, 4, 0xFFBEEAD1, "Near left"),
            DanmakuCue(5_200, 1, 0xFFFFFFFF, "Playback position"),
        )
    }
}

internal fun adjacentEpisode(
    current: WatchEpisode,
    availableEpisodes: List<WatchEpisode>,
    offset: Long,
): WatchEpisode? = availableEpisodes.firstOrNull {
    it.roadIndex == current.roadIndex && it.number == current.number + offset
}

internal suspend fun resolveAdjacentPlayback(
    previous: WatchSelection,
    offset: Long,
    automatic: Boolean,
    source: CatalogDataSource,
): WatchPlayback? {
    val refreshed = source.ruleEpisodes(previous.ruleId, previous.source)
    val current = findHistoryEpisode(previous.episode, refreshed) ?: return null
    val target = adjacentEpisode(current, refreshed, offset) ?: return null
    return resolveEpisodePlayback(previous, target, refreshed, automatic, source)
}

internal suspend fun resolvePickedPlayback(
    previous: WatchSelection,
    picked: WatchEpisode,
    source: CatalogDataSource,
): WatchPlayback? {
    if (picked == previous.episode) return null
    val refreshed = source.ruleEpisodes(previous.ruleId, previous.source)
    val episode = findPickedEpisode(picked, refreshed) ?: return null
    return resolveEpisodePlayback(previous, episode, refreshed, automatic = false, source)
}

private fun findPickedEpisode(picked: WatchEpisode, refreshed: List<WatchEpisode>): WatchEpisode? {
    val sameRoad = refreshed.filter { it.road == picked.road }
    val exact = sameRoad.filter { it.url == picked.url }
    exact.firstOrNull { it.roadIndex == picked.roadIndex && it.number == picked.number }?.let { return it }
    if (exact.isNotEmpty()) return exact.singleOrNull()

    // Signed links can change while the picker is open. Match the saved title, road and endpoint.
    return sameRoad.filter { it.number == picked.number && it.title == picked.title }
        .mapNotNull { findHistoryEpisode(picked.copy(roadIndex = it.roadIndex), listOf(it)) }
        .singleOrNull()
}

private suspend fun resolveEpisodePlayback(
    previous: WatchSelection,
    target: WatchEpisode,
    refreshed: List<WatchEpisode>,
    automatic: Boolean,
    source: CatalogDataSource,
): WatchPlayback {
    val next = previous.copy(episode = target)
    val media = source.resolveRuleEpisode(next.ruleId, target.url)
    val position = if (automatic || next.subject == null) {
        0L
    } else {
        try {
            source.savedPosition(next)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            0L
        }
    }
    return WatchPlayback(media, next, position, refreshed)
}

internal class HistoryCheckpoints {
    private var played = false
    private var wasPlaying = false
    private var lastPosition: PlaybackClock? = null
    private var queuedProgress: Pair<Long, Long>? = null
    private var checkpointAtMs: Long? = null

    fun accept(clock: PlaybackClock, nowMs: Long, force: Boolean = false): PlaybackClock? {
        if (clock.playing) played = true
        if (played && clock.ready) lastPosition = clock

        val paused = wasPlaying && !clock.playing
        wasPlaying = clock.playing
        val previousCheckpoint = checkpointAtMs
        if (!force && !paused && (!clock.playing ||
                previousCheckpoint != null && nowMs - previousCheckpoint < HISTORY_CHECKPOINT_MS)
        ) return null

        val latest = lastPosition ?: return null
        val progress = latest.positionMs to latest.durationMs
        if (progress == queuedProgress || latest.positionMs <= 0 && queuedProgress == null) return null
        queuedProgress = progress
        checkpointAtMs = nowMs
        return latest
    }
}
