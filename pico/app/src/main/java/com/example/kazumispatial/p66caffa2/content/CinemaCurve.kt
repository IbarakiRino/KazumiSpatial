package com.example.kazumispatial.p66caffa2.content

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val ARC_SEGMENTS = 24
private const val HALF_ARC_DEGREES = 13.0
private const val VERTEX_STRIDE = 8 * Float.SIZE_BYTES
private const val NORMAL_OFFSET = 3 * Float.SIZE_BYTES
private const val UV_OFFSET = 6 * Float.SIZE_BYTES

internal data class CinemaCurveVertex(
    val x: Float,
    val y: Float,
    val z: Float,
    val normalX: Float,
    val normalZ: Float,
    val u: Float,
    val v: Float,
)

internal class CinemaCurveGeometry(
    val vertices: List<CinemaCurveVertex>,
    val indices: ShortArray,
    val frontDepth: Float,
)

internal fun cinemaCurveGeometry(width: Float, height: Float): CinemaCurveGeometry {
    require(width.isFinite() && width > 0f)
    require(height.isFinite() && height > 0f)
    val halfArc = HALF_ARC_DEGREES * PI / 180.0
    // Keep the same horizontal chord as the flat video panel.
    val radius = (width / 2.0) / sin(halfArc)
    val vertices = buildList {
        for (column in 0..ARC_SEGMENTS) {
            val u = column.toFloat() / ARC_SEGMENTS
            val angle = (u * 2.0 - 1.0) * halfArc
            val x = (radius * sin(angle)).toFloat()
            val z = (radius * (1.0 - cos(angle))).toFloat()
            val normalX = -sin(angle).toFloat()
            val normalZ = cos(angle).toFloat()
            // PICO's planar video mesh uses bottom-left (0, 0) and faces +Z.
            add(CinemaCurveVertex(x, -height / 2f, z, normalX, normalZ, u, 0f))
            add(CinemaCurveVertex(x, height / 2f, z, normalX, normalZ, u, 1f))
        }
    }
    val indices = ShortArray(ARC_SEGMENTS * 6)
    for (column in 0 until ARC_SEGMENTS) {
        val bottomLeft = column * 2
        val offset = column * 6
        indices[offset] = bottomLeft.toShort()
        indices[offset + 1] = (bottomLeft + 2).toShort()
        indices[offset + 2] = (bottomLeft + 3).toShort()
        indices[offset + 3] = bottomLeft.toShort()
        indices[offset + 4] = (bottomLeft + 3).toShort()
        indices[offset + 5] = (bottomLeft + 1).toShort()
    }
    return CinemaCurveGeometry(vertices, indices, vertices.first().z)
}

internal class CinemaCurveMesh(val mesh: MeshResource, val frontDepth: Float)

internal fun createCinemaCurveMesh(width: Float, height: Float): CinemaCurveMesh? {
    val curve = cinemaCurveGeometry(width, height)
    val descriptor = RawMeshDescriptorBuilder().use { builder ->
        builder
            .streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = VERTEX_STRIDE))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3))
            .streamAttribute(
                RawMeshStreamAttribute(
                    MeshVertexAttribute.NORMAL,
                    MeshVertexAttributeType.FLOAT3,
                    recordByteOffset = NORMAL_OFFSET,
                ),
            )
            .streamAttribute(
                RawMeshStreamAttribute(
                    MeshVertexAttribute.UV0,
                    MeshVertexAttributeType.FLOAT2,
                    recordByteOffset = UV_OFFSET,
                ),
            )
            .vertexCount(curve.vertices.size)
            .indexCount(curve.indices.size)
            .boundingBox(
                BoundingBox(
                    center = Vector3(0f, 0f, curve.frontDepth / 2f),
                    halfExtent = Vector3(width / 2f, height / 2f, curve.frontDepth / 2f + 0.001f),
                ),
            )
            .addSubMesh(0, curve.indices.size, 0, "screen")
            .build()
    }
    val mesh = descriptor.use {
        RawMesh.create(it).use { raw ->
            val wroteVertices = raw.populateVertexBuffer(0) { buffer ->
                if (buffer.capacity() < curve.vertices.size * VERTEX_STRIDE) return@populateVertexBuffer false
                curve.vertices.forEachIndexed { index, vertex ->
                    val offset = index * VERTEX_STRIDE
                    buffer.putFloat(offset, vertex.x)
                    buffer.putFloat(offset + 4, vertex.y)
                    buffer.putFloat(offset + 8, vertex.z)
                    buffer.putFloat(offset + NORMAL_OFFSET, vertex.normalX)
                    buffer.putFloat(offset + NORMAL_OFFSET + 4, 0f)
                    buffer.putFloat(offset + NORMAL_OFFSET + 8, vertex.normalZ)
                    buffer.putFloat(offset + UV_OFFSET, vertex.u)
                    buffer.putFloat(offset + UV_OFFSET + 4, vertex.v)
                }
                true
            }
            if (!wroteVertices) return null

            val wroteIndices = raw.populateIndicesBuffer { buffer ->
                if (buffer.capacity() < curve.indices.size * Short.SIZE_BYTES) return@populateIndicesBuffer false
                curve.indices.forEachIndexed { index, value ->
                    buffer.putShort(index * Short.SIZE_BYTES, value)
                }
                true
            }
            if (!wroteIndices) return null
            MeshResource.createWithRawMesh(raw, "CinemaCurvedScreen")
        }
    }
    if (!mesh.valid) {
        mesh.close()
        return null
    }
    mesh.toGlobal()
    return CinemaCurveMesh(mesh, curve.frontDepth)
}
