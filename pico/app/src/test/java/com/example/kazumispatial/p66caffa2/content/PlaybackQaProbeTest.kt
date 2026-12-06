package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQaProbeTest {
    @Test
    fun requestsProduceOneFirstFrameForTheMatchingGeneration() {
        val events = mutableListOf<QaPlaybackSample>()
        val probe = PlaybackQaProbe { events.add(it) }
        probe.beginPlayback(QaMediaFormat.Hls, generation = 9, nowMs = 100)
        probe.firstFrame(VideoSpace.Shared, generation = 8, nowMs = 150, positionMs = 0)
        probe.firstFrame(VideoSpace.Shared, generation = 9, nowMs = 99, positionMs = 0)
        probe.firstFrame(VideoSpace.Shared, generation = 9, nowMs = 230, positionMs = 10)
        probe.firstFrame(VideoSpace.Shared, generation = 9, nowMs = 340, positionMs = 120)
        assertEquals(listOf(QaPlaybackSample.FirstFrame(QaMediaFormat.Hls, VideoSpace.Shared, 130)), events)
    }

    @Test
    fun switchCompletesOnTheNamedDestinationAndMeasuresPlaybackRateDrift() {
        val events = mutableListOf<QaPlaybackSample>()
        val probe = PlaybackQaProbe { events.add(it) }
        probe.beginSwitch(VideoSpace.Shared, VideoSpace.Cinema, generation = 2, nowMs = 200, positionMs = 5000, speed = 1.5f)
        probe.firstFrame(VideoSpace.Shared, generation = 2, nowMs = 280, positionMs = 5080)
        probe.firstFrame(VideoSpace.Cinema, generation = 6, nowMs = 320, positionMs = 220)
        probe.firstFrame(VideoSpace.Cinema, generation = 2, nowMs = 600, positionMs = 5400)
        probe.firstFrame(VideoSpace.Cinema, generation = 2, nowMs = 700, positionMs = 5500)
        assertEquals(listOf(QaPlaybackSample.SpaceSwitch(VideoSpace.Shared, VideoSpace.Cinema, 400, 200)), events)
    }

    @Test
    fun canceledAndResetSwitchesCannotBecomeSamples() {
        val events = mutableListOf<QaPlaybackSample>()
        val probe = PlaybackQaProbe { events.add(it) }
        probe.beginSwitch(VideoSpace.Cinema, VideoSpace.Shared, generation = 3, nowMs = 200, positionMs = 5000, speed = 1f)
        probe.cancelSwitch(VideoSpace.Shared)
        probe.firstFrame(VideoSpace.Shared, generation = 3, nowMs = 600, positionMs = 5400)
        probe.beginSwitch(VideoSpace.Shared, VideoSpace.Cinema, generation = 3, nowMs = 700, positionMs = 5500, speed = 1f)
        probe.reset()
        probe.firstFrame(VideoSpace.Cinema, generation = 3, nowMs = 900, positionMs = 5700)
        assertTrue(events.isEmpty())
    }
}
