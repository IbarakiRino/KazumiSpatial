package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackSkipPointsTest {
    @Test
    fun onlyAuthoredMarkersProduceTargetsInTheirApplicableIntervals() {
        val duration = 120_000L
        val empty = PlaybackSkipPoints()
        assertNull(empty.target(SkipPoint.IntroEnd, 10_000, duration))
        assertNull(empty.target(SkipPoint.CreditsStart, 110_000, duration))
        val marks = checkNotNull(empty.withPoint(SkipPoint.IntroEnd, 30_000, duration))
            .withPoint(SkipPoint.CreditsStart, 100_000, duration)!!
        assertEquals(30_000L, marks.target(SkipPoint.IntroEnd, 15_000, duration))
        assertNull(marks.target(SkipPoint.IntroEnd, 31_000, duration))
        assertNull(marks.target(SkipPoint.CreditsStart, 31_000, duration))
        assertEquals(duration, marks.target(SkipPoint.CreditsStart, 105_000, duration))
    }

    @Test
    fun rejectsInvalidOrReversedMarkersAndMismatchedTimeline() {
        val marks = PlaybackSkipPoints(100_000L, 20_000L, 90_000L)
        assertNull(marks.withPoint(SkipPoint.IntroEnd, 92_000, 100_000))
        assertNull(marks.withPoint(SkipPoint.CreditsStart, 20_000, 100_000))
        assertNull(marks.withPoint(SkipPoint.IntroEnd, 0, 100_000))
        assertNull(marks.withPoint(SkipPoint.CreditsStart, 100_000, 100_000))
        assertNull(marks.target(SkipPoint.IntroEnd, 10_000, 106_000))
        assertEquals(20_000L, marks.target(SkipPoint.IntroEnd, 10_000, 100_400))
    }

    @Test
    fun storageKeysDistinguishMediaURLsWithoutEmbeddingTheirCredentials() {
        val standard = playbackSkipKey("https://media.example/episode.m3u8?cut=standard&token=fixture")
        val alternate = playbackSkipKey("https://media.example/episode.m3u8?cut=extended&token=fixture")
        assertEquals(64, standard.length)
        check(standard.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(standard, alternate)
    }
}
