package com.example.kazumispatial.p66caffa2.content

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaDanmakuGeometryTest {
    @Test
    fun arcHasThreeSeparatedDistancesAndKeepsEveryPanelEdgeInFront() {
        val arc = CinemaDanmakuArc(1.5f, 0.30f)
        val sectors = CinemaDanmakuSector.entries
        val positions = sectors.map(arc::position)

        sectors.zip(positions).forEach { (sector, position) ->
            val side = position.x + 0.30f
            val front = CINEMA_SCREEN_DISTANCE_METERS - position.z
            assertEquals(sector.radius, hypot(side, front), 0.0001f)
            assertTrue(side * sector.direction > 0f)
        }
        val halfPanelWidth = CINEMA_DANMAKU_PANEL_WIDTH / 2f
        for ((sector, position) in sectors.zip(positions)) {
            val farthestZ = position.z + kotlin.math.abs(sin(arc.angle(sector))) * halfPanelWidth
            assertTrue(farthestZ < CINEMA_SCREEN_DISTANCE_METERS)
        }
        val depthBands = sectors.chunked(2)
        assertTrue(depthBands.zipWithNext().all { (farther, nearer) ->
            farther.minOf { it.radius } - nearer.maxOf { it.radius } >= 0.35f
        })
        assertTrue(positions.map { it.z }.distinct().size >= 6)
        assertTrue(positions.map { it.y }.distinct().size >= 6)
        assertTrue(sectors.map { it.fontScale }.distinct().size >= 6)
    }

    @Test
    fun allSectorsClearFlatAndCurvedScreensFromCentralSeats() {
        val sectors = CinemaDanmakuSector.entries
        val mounted = checkNotNull(CinemaTheme.ArchitecturalAuditorium.projectionSurface)
        val screens = listOf(
            1.15f to CINEMA_SCREEN_DISTANCE_METERS,
            1.5f to CINEMA_SCREEN_DISTANCE_METERS,
            1.85f to CINEMA_SCREEN_DISTANCE_METERS,
            CINEMA_MAX_WIDTH_METERS to CINEMA_MIN_DISTANCE_METERS,
            mounted.width to mounted.videoDistance,
        )
        for ((width, distance) in screens) {
            val curve = cinemaCurveGeometry(width, width * 9f / 16f)
            for (centerX in listOf(-0.30f, 0f, 0.30f)) {
                val arc = CinemaDanmakuArc(width, centerX, distance)
                for (eyeX in listOf(-0.35f, 0f, 0.35f)) {
                    for (sector in sectors) {
                        val angle = arc.angle(sector)
                        val panel = arc.position(sector)
                        val rays = listOf(-CINEMA_DANMAKU_PANEL_WIDTH / 2f, CINEMA_DANMAKU_PANEL_WIDTH / 2f)
                            .map { edge ->
                                val front = distance - panel.z - sin(angle) * edge
                                assertTrue(front > 0f)
                                (centerX + panel.x + cos(angle) * edge - eyeX) /
                                    front
                            }
                        val innerRay = rays.minOf { it * sector.direction }
                        val flatEdge = (centerX + sector.direction * width / 2f - eyeX) / distance
                        assertTrue(innerRay > flatEdge * sector.direction)
                        assertTrue(curve.vertices.all { vertex ->
                            val ray = (centerX + vertex.x - eyeX) / (distance - vertex.z)
                            innerRay > ray * sector.direction
                        })
                    }
                }
            }
        }
    }
}
