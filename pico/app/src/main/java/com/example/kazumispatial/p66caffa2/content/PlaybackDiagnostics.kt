package com.example.kazumispatial.p66caffa2.content

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val EVENT_LIMIT = 64
private const val LABEL_LIMIT = 96

internal enum class RuleResolutionStage { Search, EpisodeList, Media }

internal sealed interface PlaybackDiagnosticEvent {
    data class SurfaceChanged(val space: VideoSpace?) : PlaybackDiagnosticEvent
    data class FirstFrame(val space: VideoSpace?, val elapsedMs: Long) : PlaybackDiagnosticEvent
    data class PlaybackError(val code: Int) : PlaybackDiagnosticEvent
    data class RuleResolutionError(val stage: RuleResolutionStage, val timedOut: Boolean) : PlaybackDiagnosticEvent
}

internal data class PlaybackDiagnosticSnapshot(
    val events: List<PlaybackDiagnosticEvent> = emptyList(),
    val discardedEvents: Long = 0,
)

internal object PlaybackDiagnostics {
    private val state = MutableStateFlow(PlaybackDiagnosticSnapshot())
    val snapshots = state.asStateFlow()

    fun surfaceChanged(space: VideoSpace?) = record(PlaybackDiagnosticEvent.SurfaceChanged(space))

    fun firstFrame(space: VideoSpace?, elapsedMs: Long) =
        record(PlaybackDiagnosticEvent.FirstFrame(space, elapsedMs.coerceAtLeast(0)))

    fun playbackError(code: Int) = record(PlaybackDiagnosticEvent.PlaybackError(code))

    fun ruleResolutionError(stage: RuleResolutionStage, timedOut: Boolean) =
        record(PlaybackDiagnosticEvent.RuleResolutionError(stage, timedOut))

    fun clear() {
        state.value = PlaybackDiagnosticSnapshot()
    }

    private fun record(event: PlaybackDiagnosticEvent) {
        state.update { previous ->
            if (previous.events.size < EVENT_LIMIT) {
                previous.copy(events = previous.events + event)
            } else {
                PlaybackDiagnosticSnapshot(
                    events = previous.events.drop(1) + event,
                    discardedEvents = previous.discardedEvents + 1,
                )
            }
        }
    }
}

internal fun sanitizeDiagnosticLabel(value: String): String =
    value.take(LABEL_LIMIT).map { character ->
        if (character.isISOControl() || character.isWhitespace()) ' ' else character
    }.joinToString("").trim()
