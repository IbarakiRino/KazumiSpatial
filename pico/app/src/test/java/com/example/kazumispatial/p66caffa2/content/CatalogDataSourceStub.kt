package com.example.kazumispatial.p66caffa2.content

internal abstract class CatalogDataSourceStub : CatalogDataSource {
    override suspend fun search(query: String): List<CatalogSubject> = error("Unexpected catalog search")
    override suspend fun discover(offset: Long): List<CatalogSubject> = error("Unexpected discovery request")
    override suspend fun weeklySchedule(): List<ScheduleDay> = error("Unexpected weekly schedule request")
    override suspend fun collections(): List<CatalogCollectionEntry> = error("Unexpected collection request")
    override suspend fun collectionStatus(subjectId: Long): Long = error("Unexpected collection status")
    override suspend fun setCollectionStatus(subject: CatalogSubject, status: Long): Long =
        error("Unexpected collection update")
    override suspend fun subject(id: Long): CatalogSubject = error("Unexpected detail lookup")
    override suspend fun episodes(subjectId: Long): List<CatalogEpisode> = error("Unexpected episode lookup")
    override suspend fun rules(): List<WatchRule> = error("Unexpected rule listing")
    override suspend fun importRules(input: String): List<WatchRule> = error("Unexpected rule import")
    override suspend fun importBuiltInRules(inputs: Map<String, String>): List<WatchRule> = error("unused")
    override suspend fun importRuleBackup(input: String): List<WatchRule> = error("Unexpected rule file import")
    override suspend fun exportRules(): String = error("Unexpected rule export")
    override suspend fun ruleDefinition(ruleId: String): String = error("Unexpected rule definition")
    override suspend fun updateRuleDefinition(ruleId: String, input: String): List<WatchRule> =
        error("Unexpected rule edit")
    override suspend fun testRuleSearch(ruleId: String, input: String, query: String): WatchRuleSearchDiagnostic =
        error("Unexpected rule search test")
    override suspend fun searchRule(ruleId: String, query: String): List<WatchMatch> = error("Unexpected rule search")
    override suspend fun ruleEpisodes(ruleId: String, source: String): List<WatchEpisode> = error("Unexpected source lookup")
    override suspend fun resolveRuleEpisode(ruleId: String, episodeUrl: String): WatchMedia = error("Unexpected media resolution")
    override suspend fun history(): List<WatchHistoryEntry> = error("Unexpected history listing")
    override suspend fun removeHistory(ruleId: String, subjectId: Long): List<WatchHistoryEntry> =
        error("Unexpected history removal")
    override suspend fun savedPosition(selection: WatchSelection): Long = 0L
    override suspend fun saveProgress(selection: WatchSelection, positionMs: Long, durationMs: Long): Unit =
        error("Unexpected history write")
    override suspend fun suggestDanmakuEpisodes(subjectId: Long): List<DanmakuEpisode> =
        error("Unexpected comment match lookup")
    override suspend fun searchDanmakuAnime(query: String): DanmakuAnimeResults =
        error("Unexpected comment title search")
    override suspend fun listDanmakuEpisodes(animeId: Long): List<DanmakuEpisode> =
        error("Unexpected comment episode lookup")
    override suspend fun loadDanmaku(episodeId: Long): List<DanmakuCue> = error("Unexpected comment lookup")
    override suspend fun playerPreferences(): PlayerPreferences = PlayerPreferences(false, true, true)
    override suspend fun setPlayerPreference(preference: PlayerPreference, enabled: Boolean): PlayerPreferences =
        error("Unexpected preference update")
    override suspend fun setRuleEnabled(ruleId: String, enabled: Boolean): List<WatchRule> =
        error("Unexpected rule toggle")
    override suspend fun setRulesEnabled(ruleIds: List<String>, enabled: Boolean): List<WatchRule> =
        error("Unexpected bulk rule toggle")
    override suspend fun removeRule(ruleId: String): List<WatchRule> = error("Unexpected rule removal")
    override fun close() = Unit
}
