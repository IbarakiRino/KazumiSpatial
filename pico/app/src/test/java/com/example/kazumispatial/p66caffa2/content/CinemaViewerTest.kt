package com.example.kazumispatial.p66caffa2.content

import com.pico.spatial.core.math.Vector3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaViewerTest {
    @Test
    fun cinemaControlDeckStaysNearerThanTheScreenAndBelowItsProjectedEdge() {
        for (distance in listOf(1.4f, 2f, 2.8f)) {
            for (height in listOf(0.55f, 0.85f, 1.18f)) {
                val controls = cinemaControlPosition(0.3f, height, distance)
                val controlDistance = -controls.z
                assertTrue(controlDistance < distance && controlDistance <= 1.5f)
                assertEquals(0.3f / distance, controls.x / controlDistance, 0.0001f)
                assertTrue(controls.y / controlDistance < (-height / 2f) / distance)
            }
        }
    }

    @Test
    fun usesHorizontalGazeWithoutTiltingTheScreen() {
        assertEquals(0f, cinemaYaw(Vector3(0f, 0.4f, -1f))!!, 0.0001f)
        assertEquals(-(Math.PI / 2).toFloat(), cinemaYaw(Vector3(1f, -0.1f, 0f))!!, 0.0001f)
        assertNull(cinemaYaw(Vector3(0f, 1f, 0f)))
    }

    @Test
    fun widthAndDistanceAdjustIndependentlyWithinSupportedBounds() {
        val defaults = VideoScreenLayout()
        val larger = defaults.adjustCinemaWidth(0.1f)
        val farther = larger.adjustCinemaDistance(0.2f)
        assertEquals(1.6f, farther.cinemaWidthMeters, 0.0001f)
        assertEquals(2.2f, farther.cinemaDistanceMeters, 0.0001f)
        assertEquals(CINEMA_MIN_WIDTH_METERS, farther.adjustCinemaWidth(-10f).cinemaWidthMeters, 0.0001f)
        assertEquals(CINEMA_MAX_DISTANCE_METERS, farther.adjustCinemaDistance(10f).cinemaDistanceMeters, 0.0001f)
    }
}
