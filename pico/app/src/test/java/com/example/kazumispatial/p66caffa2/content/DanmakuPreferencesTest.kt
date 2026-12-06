package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuPreferencesTest {
    @Test
    fun densityControlsBurstAdmissionWithoutChangingTheCinemaPartition() {
        val cues = List(10) { index -> DanmakuCue(1_000L, 1L, 0xffffffffL, "Comment $index") }
        for ((density, expected) in listOf(DanmakuDensity.Low to 2, DanmakuDensity.Medium to 5, DanmakuDensity.High to 7)) {
            val timeline = DanmakuTimeline(cues, 1_000L, DanmakuLayout.from(DanmakuPreferences(density = density)))
            val all = buildList { timeline.forEachVisible(1_000L) { add(it) } }
            val sectors = buildList {
                CinemaDanmakuSector.entries.forEach { sector -> timeline.forEachVisible(1_000L, sector) { add(it) } }
            }

            assertEquals(expected, all.size)
            assertEquals(all.size, sectors.size)
            assertEquals(all.toSet(), sectors.toSet())
        }
    }

    @Test
    fun everyFontSizeAndCoverageKeepAllBandsInsideTheAreaWithoutOverlaps() {
        for (font in danmakuFontSizeRange) {
            for (coverage in danmakuCoverageRange) {
                for (density in DanmakuDensity.entries) {
                    val layout = DanmakuLayout.from(DanmakuPreferences(fontSizePercent = font, density = density, coveragePercent = coverage))
                    val positions = DanmakuBand.entries.flatMap { band ->
                        val count = if (band == DanmakuBand.Scroll) layout.scrollLanes else layout.fixedLanes
                        assertTrue(count >= 1)
                        (0 until count).map { layout.laneTop(band, it) }
                    }.sorted()

                    assertTrue(positions.first() >= 0f)
                    assertTrue(positions.last() + layout.lineHeight <= layout.coverage)
                    assertTrue(positions.zipWithNext().all { (first, next) -> next - first >= layout.lineHeight - 0.00001f })
                }
            }
        }
    }

    @Test
    fun clampsOutOfRangeStoredValuesBeforeComputingLayout() {
        val checked = DanmakuPreferences(opacityPercent = 0, fontSizePercent = Int.MAX_VALUE, coveragePercent = -1).normalized()

        assertEquals(danmakuOpacityRange.first, checked.opacityPercent)
        assertEquals(danmakuFontSizeRange.last, checked.fontSizePercent)
        assertEquals(danmakuCoverageRange.first, checked.coveragePercent)
    }
}
