package com.example.kazumispatial.p66caffa2.content

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import kotlinx.coroutines.flow.collectLatest

private const val SCROLL_LIFETIME_MS = 8_000L
private const val FIXED_LIFETIME_MS = 3_000L
private const val MAX_TEXT_WIDTH_FRACTION = 0.66f
// Every scrolling comment travels the same distance and fits within MAX_TEXT_WIDTH_FRACTION.
private const val SCROLL_START_GAP_MS = 3_300L
private const val MAX_CUE_LENGTH = 120

internal enum class DanmakuBand { Scroll, Top, Bottom }

internal data class DanmakuPlacement(
    val text: String,
    val colorArgb: Long,
    val timeMs: Long,
    val band: DanmakuBand,
    val lane: Int,
    val sector: CinemaDanmakuSector,
    val spatialFontScale: Float,
) {
    val lifetimeMs: Long
        get() = if (band == DanmakuBand.Scroll) SCROLL_LIFETIME_MS else FIXED_LIFETIME_MS

    fun progress(positionMs: Long): Float =
        ((positionMs - timeMs).toFloat() / lifetimeMs).coerceIn(0f, 1f)
}

internal class DanmakuTimeline(
    cues: List<DanmakuCue>,
    firstPositionMs: Long,
    layout: DanmakuLayout = DanmakuLayout.from(DanmakuPreferences()),
) {
    private val placements = buildList {
        val scrollLanes = LongArray(layout.scrollLanes) { -1L }
        val topLanes = LongArray(layout.fixedLanes) { -1L }
        val bottomLanes = LongArray(layout.fixedLanes) { -1L }
        val startMs = firstPositionMs.coerceAtLeast(0L)
        for (cue in cues.asSequence().filter { it.timeMs >= startMs }.sortedBy { it.timeMs }) {
            val band = when (cue.kind) {
                1L -> DanmakuBand.Scroll
                4L -> DanmakuBand.Bottom
                5L -> DanmakuBand.Top
                else -> continue
            }
            val limited = cue.text.take(MAX_CUE_LENGTH)
            val text = if (limited.lastOrNull()?.isHighSurrogate() == true) limited.dropLast(1) else limited
            if (text.isBlank()) continue

            val lanes = when (band) {
                DanmakuBand.Scroll -> scrollLanes
                DanmakuBand.Top -> topLanes
                DanmakuBand.Bottom -> bottomLanes
            }
            val gapMs = if (band == DanmakuBand.Scroll) SCROLL_START_GAP_MS else FIXED_LIFETIME_MS
            val lane = lanes.indexOfFirst { it < 0L || cue.timeMs - it >= gapMs }
            if (lane < 0) continue
            lanes[lane] = cue.timeMs
            val sectors = CinemaDanmakuSector.entries
            val sector = sectors[size % sectors.size]
            val sizeVariation = when ((size / sectors.size) % 3) {
                1 -> 0.92f
                2 -> 1.06f
                else -> 1f
            }
            add(DanmakuPlacement(text, cue.colorArgb, cue.timeMs, band, lane, sector, sector.fontScale * sizeVariation))
        }
    }

    fun forEachVisible(
        positionMs: Long,
        sector: CinemaDanmakuSector? = null,
        draw: (DanmakuPlacement) -> Unit,
    ) {
        val earliest = positionMs - SCROLL_LIFETIME_MS
        var low = 0
        var high = placements.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (placements[mid].timeMs < earliest) low = mid + 1 else high = mid
        }
        for (index in low until placements.size) {
            val placement = placements[index]
            if (placement.timeMs > positionMs) break
            if (sector != null && placement.sector != sector) continue
            if (positionMs - placement.timeMs < placement.lifetimeMs) draw(placement)
        }
    }
}

internal fun PlaybackClock.danmakuPositionAfter(elapsedMs: Long, speed: Float): Long {
    if (!playing) return positionMs
    val estimate = positionMs + (elapsedMs.coerceIn(0L, 225L) * speed).toLong()
    return if (durationMs > 0L) estimate.coerceAtMost(durationMs) else estimate
}

internal class DanmakuFrame(
    private val session: PlaybackSession,
    private val timelineState: State<DanmakuTimeline>,
    private val frameTime: LongState,
    val layout: DanmakuLayout,
    val opacity: Float,
) {
    val timeline: DanmakuTimeline get() = timelineState.value

    fun positionMs(): Long? {
        val clock = session.clock
        val position = if (clock.playing) {
            clock.danmakuPositionAfter(frameTime.longValue - session.clockSampledAtMs, session.clockPlaybackSpeed)
        } else {
            clock.positionMs
        }
        return position.takeIf { it != 0L || clock.ready }
    }
}

@Composable
internal fun DanmakuOverlay(
    session: PlaybackSession,
    cues: List<DanmakuCue>,
    modifier: Modifier = Modifier,
) {
    if (cues.isEmpty()) return
    DanmakuCanvas(rememberDanmakuFrame(session, cues), modifier)
}

@Composable
internal fun rememberDanmakuFrame(session: PlaybackSession, cues: List<DanmakuCue>): DanmakuFrame {
    val preferences = rememberDanmakuPreferenceStore().value
    val layout = remember(preferences.fontSizePercent, preferences.density, preferences.coveragePercent) {
        DanmakuLayout.from(preferences)
    }
    val opacity = preferences.opacityPercent / 100f
    val timeline = remember(session, cues, layout) {
        derivedStateOf { DanmakuTimeline(cues, session.danmakuStartMs, layout) }
    }
    val frameTime = remember(session) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(session) {
        snapshotFlow { session.clock.playing }.collectLatest { playing ->
            if (playing) {
                while (true) {
                    withFrameNanos { frameTime.longValue = SystemClock.elapsedRealtime() }
                }
            }
        }
    }
    return remember(session, timeline, frameTime, layout, opacity) {
        DanmakuFrame(session, timeline, frameTime, layout, opacity)
    }
}

@Composable
internal fun DanmakuCanvas(
    frame: DanmakuFrame,
    modifier: Modifier = Modifier,
    sector: CinemaDanmakuSector? = null,
) {
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)
    val textStyle = PicoTheme.typography.bodySmall
    Canvas(modifier.clipToBounds()) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val clockPositionMs = frame.positionMs() ?: return@Canvas
        val placementLayout = frame.layout
        val style = textStyle.copy(
            fontSize = (size.height * placementLayout.fontSize).toSp(),
            lineHeight = (size.height * placementLayout.lineHeight).toSp(),
            fontWeight = FontWeight.SemiBold,
            shadow = Shadow(Color.Black.copy(alpha = frame.opacity), Offset(1.dp.toPx(), 1.dp.toPx()), 2.dp.toPx()),
        )
        val constraints = Constraints(maxWidth = (size.width * MAX_TEXT_WIDTH_FRACTION).toInt().coerceAtLeast(1))
        clipRect(bottom = size.height * placementLayout.coverage) {
            frame.timeline.forEachVisible(clockPositionMs, sector) { placement ->
                val cueStyle = if (sector == null) style else style.copy(
                    fontSize = (size.height * placementLayout.fontSize * placement.spatialFontScale).toSp(),
                )
                val layout = textMeasurer.measure(
                    AnnotatedString(placement.text),
                    style = cueStyle,
                    constraints = constraints,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
                val x = if (placement.band == DanmakuBand.Scroll) {
                    size.width - (size.width * (1f + MAX_TEXT_WIDTH_FRACTION)) * placement.progress(clockPositionMs)
                } else {
                    (size.width - layout.size.width) / 2f
                }
                val y = size.height * placementLayout.laneTop(placement.band, placement.lane)
                val color = Color(placement.colorArgb.toInt())
                drawText(layout, color = color.copy(alpha = color.alpha * frame.opacity), topLeft = Offset(x, y))
            }
        }
    }
}
