package com.example.kazumispatial.p66caffa2.content

import com.example.kazumispatial.p66caffa2.video.stereoWaitForReleaseMs
import org.junit.Assert.assertEquals
import org.junit.Test

class StereoReleaseTimingTest {
    @Test
    fun waitsForFramesReleasedEarlyByTheDecoder() {
        assertEquals(41L, stereoWaitForReleaseMs(140_100_000L, 100_000_000L))
        assertEquals(1L, stereoWaitForReleaseMs(100_200_000L, 100_000_000L))
    }

    @Test
    fun doesNotStallOnLateUnmatchedOrOutlierFrames() {
        assertEquals(0L, stereoWaitForReleaseMs(99_000_000L, 100_000_000L))
        assertEquals(0L, stereoWaitForReleaseMs(null, 100_000_000L))
        assertEquals(0L, stereoWaitForReleaseMs(210_000_000L, 100_000_000L))
    }
}
