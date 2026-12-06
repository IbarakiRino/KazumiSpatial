package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuTimelineTest {
    @Test
    fun seekSkipsPreSeekCommentsAndKeepsNewCuesInOrder() {
        val timeline = DanmakuTimeline(
            listOf(cue(2_600L, "after"), cue(2_400L, "before"), cue(2_500L, "at destination")),
            firstPositionMs = 2_500L,
        )

        assertEquals(listOf("at destination", "after"), timeline.visibleAt(2_700L).map { it.text })
    }

    @Test
    fun pinnedCommentsExpireWhileScrollingCommentsKeepMoving() {
        val timeline = DanmakuTimeline(
            listOf(cue(1_000L, "scroll"), cue(1_000L, "top", 5L), cue(1_000L, "bottom", 4L)),
            firstPositionMs = 0L,
        )

        assertTrue(timeline.visibleAt(999L).isEmpty())
        assertEquals(listOf(DanmakuBand.Scroll, DanmakuBand.Top, DanmakuBand.Bottom), timeline.visibleAt(1_000L).map { it.band })
        assertEquals(listOf("scroll"), timeline.visibleAt(4_000L).map { it.text })
        assertEquals(0.5f, timeline.visibleAt(5_000L).single().progress(5_000L), 0f)
        assertTrue(timeline.visibleAt(9_000L).isEmpty())
    }

    @Test
    fun burstOnlyUsesAvailableLanesAndIgnoresUnsupportedModes() {
        val timeline = DanmakuTimeline(
            List(20) { cue(1_000L, "scroll $it") } +
                List(20) { cue(1_000L, "top $it", 5L) } +
                List(20) { cue(1_000L, "bottom $it", 4L) } +
                cue(1_000L, "unknown", 7L),
            firstPositionMs = 0L,
        )
        val visible = timeline.visibleAt(1_000L).groupBy { it.band }

        assertEquals(5, visible[DanmakuBand.Scroll]?.size)
        assertEquals(2, visible[DanmakuBand.Top]?.size)
        assertEquals(2, visible[DanmakuBand.Bottom]?.size)
        assertTrue(visible.values.flatten().none { it.text == "unknown" })
    }

    @Test
    fun pausedClockFreezesAndPlayingClockUsesRateWithinSampleBoundary() {
        val clock = PlaybackClock(positionMs = 1_000L, durationMs = 1_500L, ready = true)

        assertEquals(1_000L, clock.danmakuPositionAfter(elapsedMs = 200L, speed = 2f))
        val playing = clock.copy(playing = true)
        assertEquals(1_200L, playing.danmakuPositionAfter(elapsedMs = 100L, speed = 2f))
        assertEquals(1_225L, playing.danmakuPositionAfter(elapsedMs = 600L, speed = 1f))
        assertEquals(1_500L, playing.danmakuPositionAfter(elapsedMs = 200L, speed = 3f))
    }

    @Test
    fun arcSectorsPartitionCuesWithoutChangingTheirTiming() {
        val timeline = DanmakuTimeline(
            listOf(cue(900L, "before"), cue(1_050L, "scroll"), cue(1_100L, "top", 5L), cue(1_300L, "bottom", 4L)),
            firstPositionMs = 1_000L,
        )

        assertEquals(listOf("scroll"), timeline.visibleAt(1_400L, CinemaDanmakuSector.FarRight).map { it.text })
        assertEquals(listOf("top"), timeline.visibleAt(1_400L, CinemaDanmakuSector.FarLeft).map { it.text })
        for (positionMs in listOf(900L, 1_050L, 1_400L, 4_300L, 9_050L)) {
            val all = timeline.visibleAt(positionMs)
            val arc = CinemaDanmakuSector.entries.flatMap { timeline.visibleAt(positionMs, it) }
            assertEquals(all.toSet(), arc.toSet())
            assertEquals(all.size, arc.size)
        }
        assertEquals(3, timeline.visibleAt(1_400L).map { it.spatialFontScale }.distinct().size)
    }

    private fun cue(timeMs: Long, text: String, kind: Long = 1L) =
        DanmakuCue(timeMs, kind, 0xffffffffL, text)

    private fun DanmakuTimeline.visibleAt(timeMs: Long, sector: CinemaDanmakuSector? = null): List<DanmakuPlacement> =
        buildList { forEachVisible(timeMs, sector) { add(it) } }
}
