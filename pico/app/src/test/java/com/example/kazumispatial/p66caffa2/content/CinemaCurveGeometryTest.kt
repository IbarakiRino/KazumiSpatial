package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaCurveGeometryTest {
    private val width = 1.5f
    private val height = width * 9f / 16f
    private val curve = cinemaCurveGeometry(width, height)

    @Test
    fun preservesFlatScreenChordAndBendsBothEdgesTowardTheViewer() {
        val left = curve.vertices.first()
        val centre = curve.vertices[curve.vertices.size / 2 - 1]
        val right = curve.vertices.last()

        assertEquals(-width / 2f, left.x, 0.00001f)
        assertEquals(width / 2f, right.x, 0.00001f)
        assertEquals(height, right.y - left.y, 0.00001f)
        assertEquals(0f, centre.x, 0.00001f)
        assertEquals(0f, centre.z, 0.00001f)
        assertEquals(left.z, right.z, 0.00001f)
        assertEquals(left.z, curve.frontDepth, 0.00001f)
        assertTrue(curve.frontDepth in 0.07f..0.1f)
        assertTrue(curve.vertices.all { it.z in 0f..curve.frontDepth })
    }

    @Test
    fun keepsPicoVideoUvOrientationAndSmoothlyAdvancesTheUCoordinate() {
        val columns = curve.vertices.chunked(2)

        assertEquals(0f, columns.first()[0].u, 0f)
        assertEquals(1f, columns.last()[1].u, 0f)
        assertTrue(columns.zipWithNext().all { (left, right) -> left[0].u < right[0].u })
        for ((bottom, top) in columns) {
            assertEquals(bottom.u, top.u, 0f)
            assertEquals(0f, bottom.v, 0f)
            assertEquals(1f, top.v, 0f)
            assertEquals(bottom.x, top.x, 0f)
            assertEquals(bottom.z, top.z, 0f)
        }
    }

    @Test
    fun indexesCompleteFrontFacingTrianglesWithUnitNormals() {
        assertEquals((curve.vertices.size / 2 - 1) * 6, curve.indices.size)
        assertTrue(curve.indices.all { it.toInt() in curve.vertices.indices })
        for ((first, second, third) in curve.indices.asList().chunked(3)) {
            val a = curve.vertices[first.toInt()]
            val b = curve.vertices[second.toInt()]
            val c = curve.vertices[third.toInt()]
            val crossZ = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
            assertTrue(crossZ > 0f)
        }
        for (vertex in curve.vertices) {
            assertTrue(vertex.normalZ > 0f)
            assertEquals(1f, vertex.normalX * vertex.normalX + vertex.normalZ * vertex.normalZ, 0.00001f)
        }
    }
}
