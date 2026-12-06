package com.example.kazumispatial.p66caffa2.content

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaAmbientTintTest {
    @Test
    fun blackLeavesTheWallNeutralAndBrightPixelsHaveABoundedContribution() {
        val neutral = CinemaAmbientTint.Neutral
        assertEquals(neutral, cinemaAmbientTintFromArgb(intArrayOf(0xff000000.toInt())))
        assertEquals(neutral, cinemaAmbientTintFromArgb(intArrayOf()))

        val white = cinemaAmbientTintFromArgb(IntArray(96) { 0xffffffff.toInt() })
        assertEquals(0.054f, white.red, 0.0001f)
        assertEquals(0.055f, white.green, 0.0001f)
        assertEquals(0.058f, white.blue, 0.0001f)
    }

    @Test
    fun averagingInLinearLightPreservesChromaticBalance() {
        val base = CinemaAmbientTint.Neutral
        val redAndBlack = cinemaAmbientTintFromArgb(intArrayOf(0xffff0000.toInt(), 0xff000000.toInt()))
        val middleRed = cinemaAmbientTintFromArgb(intArrayOf(0xff800000.toInt()))
        assertEquals(base.red + 0.0225f, redAndBlack.red, 0.0001f)
        assertEquals(base.green, redAndBlack.green, 0f)
        assertEquals(base.blue, redAndBlack.blue, 0f)
        assertTrue(middleRed.red < redAndBlack.red)
    }

    @Test
    fun evenAbruptFrameCutsChangeGraduallyAndSettleAtNeutralOnFallback() {
        val bright = cinemaAmbientTintFromArgb(intArrayOf(0xffffffff.toInt()))
        var tint = CinemaAmbientTint.Neutral
        repeat(24) {
            val next = tint.toward(bright)
            assertTrue(next.red >= tint.red)
            assertBounded(tint, next)
            tint = next
        }
        assertEquals(bright, tint)

        repeat(24) {
            val next = tint.toward(CinemaAmbientTint.Neutral)
            assertTrue(next.red <= tint.red)
            assertBounded(tint, next)
            tint = next
        }
        assertEquals(CinemaAmbientTint.Neutral, tint)
    }

    private fun assertBounded(from: CinemaAmbientTint, to: CinemaAmbientTint) {
        assertTrue(abs(to.red - from.red) <= 0.0051f)
        assertTrue(abs(to.green - from.green) <= 0.0051f)
        assertTrue(abs(to.blue - from.blue) <= 0.0051f)
    }
}
