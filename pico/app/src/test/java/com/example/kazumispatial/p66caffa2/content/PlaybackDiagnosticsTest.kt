package com.example.kazumispatial.p66caffa2.content

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaybackDiagnosticsTest {
    @Before
    fun setUp() {
        PlaybackDiagnostics.clear()
    }

    @After
    fun tearDown() {
        PlaybackDiagnostics.clear()
    }

    @Test
    fun keepsTheMostRecentEventsInOrder() {
        repeat(70) { PlaybackDiagnostics.playbackError(it) }

        val snapshot = PlaybackDiagnostics.snapshots.value
        assertEquals(6L, snapshot.discardedEvents)
        assertEquals((6 until 70).map { PlaybackDiagnosticEvent.PlaybackError(it) }, snapshot.events)
    }

    @Test
    fun clearResetsTypedEventsAndDroppedCount() {
        repeat(70) { PlaybackDiagnostics.playbackError(it) }
        PlaybackDiagnostics.clear()

        PlaybackDiagnostics.surfaceChanged(VideoSpace.Cinema)
        PlaybackDiagnostics.firstFrame(VideoSpace.Cinema, -1)
        assertEquals(
            PlaybackDiagnosticSnapshot(
                listOf(
                    PlaybackDiagnosticEvent.SurfaceChanged(VideoSpace.Cinema),
                    PlaybackDiagnosticEvent.FirstFrame(VideoSpace.Cinema, 0),
                ),
            ),
            PlaybackDiagnostics.snapshots.value,
        )
    }

    @Test
    fun makesDeviceLabelsSingleLineAndBounded() {
        val result = sanitizeDiagnosticLabel("  PICO\r\nSpace\u2028Pro\u0000 ".repeat(12))

        assertTrue(result.startsWith("PICO  Space Pro"))
        assertTrue(result.length <= 96)
        assertFalse(result.any { it.isISOControl() || it == '\u2028' })
    }

    @Test
    fun errorRecordsAStageAndTypeWithoutSourceInputs() {
        PlaybackDiagnostics.ruleResolutionError(RuleResolutionStage.Media, timedOut = true)
        assertEquals(
            listOf(PlaybackDiagnosticEvent.RuleResolutionError(RuleResolutionStage.Media, true)),
            PlaybackDiagnostics.snapshots.value.events,
        )
    }
}
