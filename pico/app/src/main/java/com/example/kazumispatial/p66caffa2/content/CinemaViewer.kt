package com.example.kazumispatial.p66caffa2.content

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

private const val CONTROL_REACH_METERS = 1.50f
private const val SCREEN_CLEARANCE_METERS = 0.10f
private const val CONTROL_GAP_METERS = 0.055f

internal fun cinemaControlPosition(screenX: Float, screenHeight: Float, screenDistance: Float): Vector3 {
    val controlsDistance = minOf(CONTROL_REACH_METERS, screenDistance - SCREEN_CLEARANCE_METERS)
    val projection = controlsDistance / screenDistance
    return Vector3(screenX * projection, -screenHeight / 2f * projection - CONTROL_GAP_METERS, -controlsDistance)
}

internal fun cinemaYaw(forward: Vector3): Float? {
    val horizontalSquared = forward.x * forward.x + forward.z * forward.z
    return if (forward.isFinite() && horizontalSquared > 0.01f) atan2(-forward.x, -forward.z) else null
}

internal suspend fun centerCinemaOnViewer(anchor: Entity): Boolean {
    val tracking = HMDTrackingProvider()
    return try {
        tracking.start()
        val worldPose = withTimeoutOrNull(1_450L) {
            // The runtime can briefly return the previous Stage pose while switching spaces.
            delay(800L)
            tracking.latestData?.hmdPose?.takeIf { it.position.isFinite() && it.position.length() > 0.001f }
                ?: tracking.dataFlow.map { it.hmdPose }.first { it.position.isFinite() && it.position.length() > 0.001f }
        } ?: return false
        val parent = anchor.getParent()
        val position = parent?.convertPositionFrom(worldPose.position, null) ?: worldPose.position
        val rotation = parent?.convertRotationFrom(worldPose.rotation, null) ?: worldPose.rotation
        val yaw = cinemaYaw(rotation.rotateVector(Vector3(0f, 0f, -1f))) ?: return false
        val transform = anchor.components[TransformComponent::class.java] ?: return false
        transform.setPosition(position)
        transform.setQuaternion(Quat(0f, sin(yaw / 2f), 0f, cos(yaw / 2f)))
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: RuntimeException) {
        false
    } finally {
        runCatching { tracking.stop() }
    }
}
