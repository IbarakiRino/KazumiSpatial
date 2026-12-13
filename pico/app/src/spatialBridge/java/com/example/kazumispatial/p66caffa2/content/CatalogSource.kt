package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import com.example.kazumispatial.bridge.FlutterError
import com.example.kazumispatial.bridge.SpatialBangumiSubject
import com.example.kazumispatial.bridge.SpatialPlaybackSelection
import com.example.kazumispatial.bridge.SpatialPlayerPreferences
import com.example.kazumispatial.bridge.SpatialRule
import com.example.kazumispatial.bridge.SpatialRuleEpisode
import com.example.kazumispatial.bridge.SpatialWatchHistory
import com.example.kazumispatial.p66caffa2.bridge.SpatialCoreRuntime
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val ruleWrites = Mutex()

// The bridge persists local rule changes asynchronously. Keep the write lock until its reply,
// even if the page that initiated the operation closes.
private suspend fun <T> writeRuleStore(write: suspend () -> T): T =
    ruleWrites.withLock { withContext(NonCancellable) { write() } }

internal fun createCatalogDataSource(context: Context): CatalogDataSource? =
    FlutterCatalogDataSource(context)

private class FlutterCatalogDataSource(
    context: Context,
    private val runtime: SpatialCoreRuntime = SpatialCoreRuntime(context),
) : CatalogDataSource, WebDavSync by FlutterWebDavSync(runtime) {
    private val applicationContext = context.applicationContext

    override suspend fun localStorageReadyAtMs(): Long? = runtime.localStorageReadyAtMs()

    override suspend fun search(query: String): List<CatalogSubject> =
        runtime.searchSubjects(query).map(SpatialBangumiSubject::toCatalogSubject)

    override suspend fun subject(id: Long): CatalogSubject =
        runtime.getSubject(id).toCatalogSubject()

    override suspend fun discover(offset: Long): List<CatalogSubject> =
        runtime.request { getDiscoverSubjects(offset) }.map(SpatialBangumiSubject::toCatalogSubject)

    override suspend fun weeklySchedule(): List<ScheduleDay> =
        runtime.request { getWeeklySchedule() }.map { entry ->
            ScheduleDay(
                weekday = entry.weekday,
                subjects = entry.subjects.map(SpatialBangumiSubject::toCatalogSubject),
            )
        }

    override suspend fun collections(): List<CatalogCollectionEntry> =
        runtime.request { listCollections() }.map {
            CatalogCollectionEntry(
                subject = it.subject.toCatalogSubject(),
                status = it.status,
                updatedAtMs = it.updatedAtMs,
            )
        }

    override suspend fun collectionStatus(subjectId: Long): Long =
        runtime.request { getCollectionStatus(subjectId) }

    override suspend fun setCollectionStatus(subject: CatalogSubject, status: Long): Long =
        runtime.request { this.setCollectionStatus(subject.toSpatialSubject(), status) }

    override suspend fun episodes(subjectId: Long): List<CatalogEpisode> =
        runtime.request { listEpisodes(subjectId) }.map { CatalogEpisode(it.id, it.label, it.title) }

    override suspend fun rules(): List<WatchRule> =
        runtime.request { listRules() }.map(SpatialRule::toWatchRule)

    override suspend fun importRules(input: String): List<WatchRule> =
        writeRuleStore {
            runtime.request(timeoutMs = null) { importRules(input) }.map(SpatialRule::toWatchRule)
        }

    override suspend fun importBuiltInRules(inputs: Map<String, String>): List<WatchRule> =
        writeRuleStore {
            val installed = rules()
            val added = inputs.filterKeys { name -> installed.none { it.id.equals(name, ignoreCase = true) } }
            if (added.isEmpty()) {
                installed
            } else {
                val json = added.values.joinToString(prefix = "[", postfix = "]")
                runtime.request(timeoutMs = null) { importRules(json) }.map(SpatialRule::toWatchRule)
            }
        }

    override suspend fun importRuleBackup(input: String): List<WatchRule> =
        ruleBackupRequest {
            writeRuleStore { runtime.request(timeoutMs = null) { this.importRuleBackup(input) } }
        }.map(SpatialRule::toWatchRule)

    override suspend fun exportRules(): String =
        ruleBackupRequest { runtime.request { this.exportRules() } }

    override suspend fun ruleDefinition(ruleId: String): String =
        ruleEditorRequest { runtime.request { getRuleDefinition(ruleId) } }

    override suspend fun updateRuleDefinition(ruleId: String, input: String): List<WatchRule> =
        ruleEditorRequest {
            writeRuleStore { runtime.request(timeoutMs = null) { this.updateRuleDefinition(ruleId, input) } }
        }.map(SpatialRule::toWatchRule)

    override suspend fun testRuleSearch(ruleId: String, input: String, query: String): WatchRuleSearchDiagnostic =
        ruleEditorRequest { runtime.request { this.testRuleSearch(ruleId, input, query) } }.let {
            WatchRuleSearchDiagnostic(it.status, it.searchableMatches, it.diagnosticCount, it.elapsedMs)
        }

    private suspend fun <T> ruleEditorRequest(operation: suspend () -> T): T = try {
        operation()
    } catch (failure: FlutterError) {
        throw RuleEditorFailure(failure.code)
    }

    private suspend fun <T> ruleBackupRequest(operation: suspend () -> T): T =
        try {
            operation()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: FlutterError) {
            if (failure.code == "rule_backup_too_large") throw RuleDocumentTooLarge()
            throw IOException()
        } catch (_: Exception) {
            throw IOException()
        }

    override suspend fun setRuleEnabled(ruleId: String, enabled: Boolean): List<WatchRule> =
        runtime.request { this.setRuleEnabled(ruleId, enabled) }.map(SpatialRule::toWatchRule)

    override suspend fun setRulesEnabled(ruleIds: List<String>, enabled: Boolean): List<WatchRule> =
        runtime.request(timeoutMs = null) { this.setRulesEnabled(ruleIds, enabled) }.map(SpatialRule::toWatchRule)

    override suspend fun removeRule(ruleId: String): List<WatchRule> =
        writeRuleStore { runtime.request(timeoutMs = null) { this.removeRule(ruleId) } }
            .map(SpatialRule::toWatchRule)

    override suspend fun searchRule(ruleId: String, query: String): List<WatchMatch> =
        sourceRequest { runtime.request { searchRule(ruleId, query) } }.map { WatchMatch(it.title, it.source) }

    override suspend fun ruleEpisodes(ruleId: String, source: String): List<WatchEpisode> =
        sourceRequest { runtime.request { listRuleEpisodes(ruleId, source) } }.map(SpatialRuleEpisode::toWatchEpisode)

    override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia {
        val media = try {
            sourceRequest { runtime.request { resolveRuleEpisode(ruleId, episodeUrl) } }
        } catch (failure: FlutterError) {
            if (failure.code != "html_resolution_unavailable") throw failure
            val hint = failure.details as? Map<*, *>
            val fallback = resolvePublicVideoPage(applicationContext, episodeUrl) ?: throw failure
            return fallback.copy(
                userAgent = hint?.get("userAgent") as? String ?: fallback.userAgent,
                referer = hint?.get("referer") as? String ?: fallback.referer,
            )
        }
        return WatchMedia(
            url = media.url,
            isHls = media.isHls,
            userAgent = media.userAgent,
            referer = media.referer,
        )
    }

    private suspend fun <T> sourceRequest(operation: suspend () -> T): T = try {
        operation()
    } catch (failure: FlutterError) {
        if (failure.code == "rule_request_timeout") throw WatchSourceTimeout()
        if (failure.code == "rule_verification_required") throw WatchSourceVerificationRequired()
        throw failure
    }

    override suspend fun history(): List<WatchHistoryEntry> =
        runtime.request { listHistory() }.map(SpatialWatchHistory::toWatchHistoryEntry)

    override suspend fun removeHistory(ruleId: String, subjectId: Long): List<WatchHistoryEntry> =
        runtime.request(timeoutMs = null) { this.removeHistory(ruleId, subjectId) }
            .map(SpatialWatchHistory::toWatchHistoryEntry)

    override suspend fun savedPosition(selection: WatchSelection): Long {
        val spatialSelection = selection.toSpatialSelection() ?: return 0L
        return runtime.request { this.savedPosition(spatialSelection) }
    }

    override suspend fun saveProgress(selection: WatchSelection, positionMs: Long, durationMs: Long) {
        val spatialSelection = selection.toSpatialSelection() ?: return
        runtime.request { this.saveProgress(spatialSelection, positionMs, durationMs) }
    }

    override suspend fun playerPreferences(): PlayerPreferences =
        runtime.request { getPlayerPreferences() }.toPlayerPreferences()

    override suspend fun setPlayerPreference(
        preference: PlayerPreference,
        enabled: Boolean,
    ): PlayerPreferences =
        runtime.request { setPlayerPreference(preference.bridgeKey, enabled) }.toPlayerPreferences()

    override suspend fun suggestDanmakuEpisodes(subjectId: Long): List<DanmakuEpisode> =
        danmakuRequest {
            runtime.request { this.suggestDanmakuEpisodes(subjectId) }.map { DanmakuEpisode(it.id, it.title) }
        }

    override suspend fun searchDanmakuAnime(query: String): DanmakuAnimeResults =
        danmakuRequest {
            val result = runtime.request { this.searchDanmakuAnime(query) }
            DanmakuAnimeResults(result.animes.map { DanmakuAnime(it.id, it.title, it.type) }, result.hasMore)
        }

    override suspend fun listDanmakuEpisodes(animeId: Long): List<DanmakuEpisode> =
        danmakuRequest {
            runtime.request { this.listDanmakuEpisodes(animeId) }.map { DanmakuEpisode(it.id, it.title) }
        }

    override suspend fun loadDanmaku(episodeId: Long): List<DanmakuCue> =
        danmakuRequest {
            runtime.request { this.loadDanmaku(episodeId) }.map {
                DanmakuCue(timeMs = it.timeMs, kind = it.kind, colorArgb = it.colorArgb, text = it.text)
            }
        }

    private suspend fun <T> danmakuRequest(operation: suspend () -> T): T =
        try {
            operation()
        } catch (failure: FlutterError) {
            if (failure.code != "danmaku_not_configured") throw failure
            throw DanmakuNotConfiguredException()
        }

    override fun close() {
        runtime.close()
    }
}

private fun SpatialWatchHistory.toWatchHistoryEntry() = WatchHistoryEntry(
    selection = selection.toWatchSelection(),
    positionMs = positionMs,
    updatedAtMs = updatedAtMs,
)

private fun SpatialBangumiSubject.toCatalogSubject() = CatalogSubject(
    id = id,
    title = title,
    localizedTitle = localizedTitle,
    summary = summary,
    coverUrl = coverUrl,
)

private fun CatalogSubject.toSpatialSubject() = SpatialBangumiSubject(
    id = id,
    title = title,
    localizedTitle = localizedTitle,
    summary = summary,
    coverUrl = coverUrl,
)

private fun SpatialRule.toWatchRule() = WatchRule(id, name, enabled, version, sourceOrigin)

private fun SpatialPlayerPreferences.toPlayerPreferences() = PlayerPreferences(
    privateMode = privateMode,
    resumePlayback = resumePlayback,
    autoPlayNext = autoPlayNext,
)

private fun SpatialRuleEpisode.toWatchEpisode() = WatchEpisode(
    road = road,
    title = title,
    url = url,
    roadIndex = roadIndex,
    number = number,
)

private fun SpatialPlaybackSelection.toWatchSelection() = WatchSelection(
    subject = subject.toCatalogSubject(),
    ruleId = ruleId,
    source = source,
    episode = episode.toWatchEpisode(),
)

private fun WatchSelection.toSpatialSelection(): SpatialPlaybackSelection? =
    subject?.let {
        SpatialPlaybackSelection(
            subject = it.toSpatialSubject(),
            ruleId = ruleId,
            source = source,
            episode = SpatialRuleEpisode(
                road = episode.road,
                title = episode.title,
                url = episode.url,
                roadIndex = episode.roadIndex,
                number = episode.number,
            ),
        )
    }
