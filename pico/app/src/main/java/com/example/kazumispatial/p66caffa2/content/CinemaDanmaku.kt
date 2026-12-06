package com.example.kazumispatial.p66caffa2.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialViewAttachments
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal const val CINEMA_DANMAKU_PANEL_WIDTH = 0.68f
internal const val CINEMA_DANMAKU_PANEL_HEIGHT = 0.72f

internal enum class CinemaDanmakuSector(
    val direction: Float,
    val angleDegrees: Float,
    val radius: Float,
    val heightOffset: Float,
    val fontScale: Float,
) {
    FarRight(1f, 0f, 2.38f, 0.30f, 1.16f),
    FarLeft(-1f, 0f, 2.48f, 0.43f, 0.94f),
    MiddleRight(1f, 51f, 1.55f, -0.18f, 1.24f),
    MiddleLeft(-1f, 51f, 1.64f, -0.08f, 1.12f),
    NearRight(1f, 67f, 1.06f, 0.24f, 0.98f),
    NearLeft(-1f, 67f, 1.15f, 0.10f, 1.08f),
}

internal class CinemaDanmakuArc(
    screenWidth: Float,
    private val screenCenterX: Float,
    private val screenDistance: Float = CINEMA_SCREEN_DISTANCE_METERS,
) {
    private val frontAngle = atan2(
        screenWidth / 2f + abs(screenCenterX) + 0.20f,
        screenDistance,
    )

    // Coordinates are relative to the video entity. The arc stays centered on the seat when the video moves.
    fun angle(sector: CinemaDanmakuSector): Float {
        val panelHalfAngle = atan2(CINEMA_DANMAKU_PANEL_WIDTH / 2f, sector.radius)
        val nominal = Math.toRadians(sector.angleDegrees.toDouble()).toFloat()
        val offset = maxOf(nominal, frontAngle + panelHalfAngle)
        return sector.direction * offset
    }

    fun position(sector: CinemaDanmakuSector): Vector3 {
        val angle = angle(sector)
        return Vector3(
            sin(angle) * sector.radius - screenCenterX,
            sector.heightOffset,
            screenDistance - cos(angle) * sector.radius,
        )
    }

    fun attach(video: Entity, attachments: SpatialViewAttachments): Boolean {
        return try {
            val panels = CinemaDanmakuSector.entries.map { sector ->
                attachments.entity(sector) ?: return false
            }
            if (!positionPanels(attachments)) return false
            panels.forEach { video.addChild(it) }
            true
        } catch (error: RuntimeException) {
            Log.w(PLAYBACK_TAG, "Cinema danmaku arc setup failed (${error.javaClass.simpleName})")
            false
        }
    }

    fun positionPanels(attachments: SpatialViewAttachments): Boolean = try {
        CinemaDanmakuSector.entries.all { sector ->
            val transform = attachments.entity(sector)?.components?.get(TransformComponent::class.java)
                ?: return@all false
            val halfYaw = -angle(sector) / 2f
            transform.setPosition(position(sector))
            transform.setQuaternion(Quat(0f, sin(halfYaw), 0f, cos(halfYaw)))
            true
        }
    } catch (error: RuntimeException) {
        Log.w(PLAYBACK_TAG, "Cinema danmaku arc positioning failed (${error.javaClass.simpleName})")
        false
    }
}
