package com.example.kazumispatial.p66caffa2.content

internal data class CatalogEpisode(val id: Long, val label: String, val title: String)

internal data class WatchRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val version: String? = null,
    val sourceOrigin: String? = null,
)

internal data class PlayerPreferences(
    val privateMode: Boolean,
    val resumePlayback: Boolean,
    val autoPlayNext: Boolean,
)

internal enum class PlayerPreference(val bridgeKey: String) {
    PrivateMode("privateMode"),
    ResumePlayback("resumePlayback"),
    AutoPlayNext("autoPlayNext"),
}

internal data class WatchMatch(val title: String, val source: String)

internal data class WatchEpisode(
    val road: String,
    val title: String,
    val url: String,
    val roadIndex: Long = 0,
    val number: Long = 1,
)

internal data class WatchMedia(val url: String, val isHls: Boolean, val userAgent: String?, val referer: String?)

internal data class WatchRequest(
    val subject: CatalogSubject? = null,
    val episode: CatalogEpisode? = null,
    val sourceSwitch: WatchSourceSwitch? = null,
    val initialQuery: String? = null,
    val follow: SourceFollow? = null,
)

internal data class WatchSourceSwitch(
    val previous: WatchSelection,
    val positionMs: Long,
    val playing: Boolean,
)

internal data class WatchSelection(
    val subject: CatalogSubject?,
    val ruleId: String,
    val source: String,
    val episode: WatchEpisode,
    val title: String = subject?.displayTitle.orEmpty(),
)

internal data class WatchPlayback(
    val media: WatchMedia,
    val selection: WatchSelection,
    val startPositionMs: Long,
    val availableEpisodes: List<WatchEpisode> = emptyList(),
    val startPlaying: Boolean = true,
)

internal data class WatchHistoryEntry(val selection: WatchSelection, val positionMs: Long, val updatedAtMs: Long) {
    val subject: CatalogSubject get() = checkNotNull(selection.subject)
}

internal data class DanmakuCue(val timeMs: Long, val kind: Long, val colorArgb: Long, val text: String)

internal class DanmakuNotConfiguredException : IllegalStateException()
