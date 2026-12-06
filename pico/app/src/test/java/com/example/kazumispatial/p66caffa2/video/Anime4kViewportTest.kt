package com.example.kazumispatial.p66caffa2.video

import org.junit.Assert.assertEquals
import org.junit.Test

class Anime4kViewportTest {
    @Test
    fun letterboxesWideVideoAndUsesAnamorphicPixelAspect() {
        val viewport = fitAnime4kImage(Anime4kSourceSize(720, 576, 64f / 45f), Anime4kSize(900, 900))
        assertEquals(Anime4kSize(900, 506), viewport)
    }

    @Test
    fun pillarboxesPortraitVideoWithoutExceedingTheDestination() {
        val viewport = fitAnime4kImage(Anime4kSourceSize(1080, 1920, 1f), Anime4kSize(1920, 1080))
        assertEquals(Anime4kSize(608, 1080), viewport)
    }

    @Test
    fun usesSquarePixelsWhenTheDecoderRatioIsUnavailable() {
        val source = Anime4kSourceSize(32, 16, Float.NaN)
        assertEquals(Anime4kSize(80, 40), fitAnime4kImage(source, Anime4kSize(80, 80)))
    }
}
