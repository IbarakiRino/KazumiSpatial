// SPDX-License-Identifier: GPL-3.0-only
package com.example.kazumispatial.p66caffa2.video

import java.nio.ByteBuffer
import java.util.Arrays
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val STEREO_MAX_DEPTH_AGE_NS = 430_000_000L
private const val HOLD_DEPTH_NS = 230_000_000L
private const val SEPARATION = 0.0042f
private const val STRENGTH_RAMP_NS = 160_000_000L
private const val MAX_PRESENTATION_STEP_NS = 50_000_000L

/** Changes disparity gradually when the producer misses its next depth update. */
internal class StereoDisparityEnvelope {
    private var strength = 0f
    private var updatedAtNs = 0L

    fun reset() {
        strength = 0f
        updatedAtNs = 0L
    }

    fun update(depthAgeNs: Long, nowNs: Long): Float {
        val target = when {
            depthAgeNs <= HOLD_DEPTH_NS -> 1f
            depthAgeNs >= STEREO_MAX_DEPTH_AGE_NS -> 0f
            else -> (STEREO_MAX_DEPTH_AGE_NS - depthAgeNs).toFloat() /
                (STEREO_MAX_DEPTH_AGE_NS - HOLD_DEPTH_NS)
        }
        val elapsed = if (updatedAtNs == 0L) 16_000_000L else (nowNs - updatedAtNs).coerceIn(0, MAX_PRESENTATION_STEP_NS)
        updatedAtNs = nowNs
        val step = elapsed.toFloat() / STRENGTH_RAMP_NS
        strength += (target - strength).coerceIn(-step, step)
        return SEPARATION * strength
    }
}

internal data class StereoDepthMap(val bytes: ByteBuffer, val startsShot: Boolean)

/** Stabilizes depth range and individual samples while keeping genuine cuts separate. */
internal class StereoDepthNormalizer(
    private val colorWidth: Int,
    private val colorHeight: Int,
    depthWidth: Int,
    depthHeight: Int,
) {
    private val size = depthWidth * depthHeight
    private val samples = FloatArray(1024)
    private val colorSignature = FloatArray(64)
    private val filteredDepth = FloatArray(size)
    private val output = ByteBuffer.allocateDirect(size)
    private var lastEpoch = -1
    private var lower = 0f
    private var upper = 0f

    fun normalize(depth: FloatArray, rgba: ByteBuffer, epoch: Int): StereoDepthMap? {
        check(depth.size == size)
        var used = 0
        val stride = maxOf(1, depth.size / samples.size)
        for (index in depth.indices step stride) {
            val value = depth[index]
            if (value.isFinite() && used < samples.size) samples[used++] = value
        }
        if (used < 16) return null
        Arrays.sort(samples, 0, used)
        val low = samples[used * 3 / 100]
        val high = samples[used * 97 / 100]
        if (!(high - low).isFinite() || high - low <= 0.0001f) return null

        val changedScene = observeScene(rgba)
        val startsShot = lastEpoch != epoch || changedScene
        lastEpoch = epoch
        if (startsShot) {
            lower = low
            upper = high
        } else {
            lower += (low - lower) * 0.16f
            upper += (high - upper) * 0.16f
        }

        val range = upper - lower
        output.clear()
        for (index in depth.indices) {
            val previous = filteredDepth[index]
            val raw = depth[index]
            val target = if (raw.isFinite()) ((raw - lower) / range).coerceIn(0f, 1f) else if (startsShot) 0.5f else previous
            val filtered = if (startsShot) target else previous + ((target - previous) * 0.30f).coerceIn(-0.10f, 0.10f)
            filteredDepth[index] = filtered
            output.put((filtered * 255f).roundToInt().toByte())
        }
        output.flip()
        return StereoDepthMap(output, startsShot)
    }

    private fun observeScene(rgba: ByteBuffer): Boolean {
        var delta = 0f
        var changedCells = 0
        for (index in colorSignature.indices) {
            val col = index % 8
            val row = index / 8
            val luma = (
                luminance(rgba, (col * 4 + 1) * colorWidth / 32, (row * 4 + 1) * colorHeight / 32) +
                    luminance(rgba, (col * 4 + 3) * colorWidth / 32, (row * 4 + 1) * colorHeight / 32) +
                    luminance(rgba, (col * 4 + 1) * colorWidth / 32, (row * 4 + 3) * colorHeight / 32) +
                    luminance(rgba, (col * 4 + 3) * colorWidth / 32, (row * 4 + 3) * colorHeight / 32)
                ) * 0.25f
            val change = abs(luma - colorSignature[index])
            delta += change
            if (change > 0.19f) changedCells++
            colorSignature[index] = luma
        }
        return delta / colorSignature.size > 0.24f && changedCells >= 36
    }

    private fun luminance(rgba: ByteBuffer, x: Int, y: Int): Float {
        val offset = (y * colorWidth + x) * 4
        return ((rgba.get(offset).toInt() and 255) * 0.21f +
            (rgba.get(offset + 1).toInt() and 255) * 0.72f +
            (rgba.get(offset + 2).toInt() and 255) * 0.07f) / 255f
    }
}
