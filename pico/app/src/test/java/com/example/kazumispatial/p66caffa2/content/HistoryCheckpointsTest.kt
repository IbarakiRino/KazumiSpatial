package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryCheckpointsTest {
    @Test
    fun doesNotSaveAPreparedResumeBeforePlaybackStarts() {
        val checkpoints = HistoryCheckpoints()
        assertNull(checkpoints.accept(PlaybackClock(35_000, 90_000, false, true), 10_000, force = true))
    }

    @Test
    fun capturesPauseWithoutWaitingForTheNextPeriodicCheckpoint() {
        val checkpoints = HistoryCheckpoints()
        checkpoints.accept(PlaybackClock(1_100, 30_000, true, true), 1_500)
        val advanced = PlaybackClock(2_300, 30_000, true, true)
        assertNull(checkpoints.accept(advanced, 2_300))

        val paused = advanced.copy(playing = false)
        assertEquals(paused, checkpoints.accept(paused, 2_400))
        assertNull(checkpoints.accept(paused, 2_450, force = true))
    }

    @Test
    fun usesTheLastLoadedPositionWhenTheSurfaceDisappears() {
        val checkpoints = HistoryCheckpoints()
        checkpoints.accept(PlaybackClock(900, 30_000, true, true), 1_000)
        val latest = PlaybackClock(2_100, 30_000, true, true)
        assertNull(checkpoints.accept(latest, 2_100))
        assertEquals(latest, checkpoints.accept(PlaybackClock(), 2_200))
    }

    @Test
    fun savesAnExplicitReturnToTheBeginningInsteadOfTheOldPosition() {
        val checkpoints = HistoryCheckpoints()
        checkpoints.accept(PlaybackClock(5_000, 30_000, true, true), 10_000)
        val beginning = PlaybackClock(0, 30_000, false, true)

        assertEquals(beginning, checkpoints.accept(beginning, 10_100))
    }
}
