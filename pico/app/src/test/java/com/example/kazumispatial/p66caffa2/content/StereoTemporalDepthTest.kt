package com.example.kazumispatial.p66caffa2.content

import com.example.kazumispatial.p66caffa2.video.STEREO_MAX_DEPTH_AGE_NS
import com.example.kazumispatial.p66caffa2.video.StereoDepthNormalizer
import com.example.kazumispatial.p66caffa2.video.StereoDisparityEnvelope
import java.nio.ByteBuffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StereoTemporalDepthTest {
    @Test
    fun lateDepthHoldsShortGapsAndRecoversWithoutAJump() {
        val envelope = StereoDisparityEnvelope()
        val base = 1_000_000_000L
        var full = 0f
        repeat(8) { full = envelope.update(45_000_000L, base + 42_000_000L * it) }
        val held = envelope.update(175_000_000L, base + 336_000_000L)
        val faded = envelope.update(STEREO_MAX_DEPTH_AGE_NS, base + 378_000_000L)
        val recovering = envelope.update(25_000_000L, base + 388_000_000L)
        assertTrue(held == full)
        assertTrue(faded > 0f && faded < full)
        assertTrue(recovering > faded && recovering < full)
    }

    @Test
    fun withinShotOutliersAreBoundedAndInvalidMapsDoNotResetHistory() {
        val normalizer = StereoDepthNormalizer(16, 16, 16, 16)
        val color = solidRgba(160)
        val base = FloatArray(256) { it / 255f }
        val first = requireNotNull(normalizer.normalize(base, color, 3))
        assertTrue(first.startsShot)
        val before = first.bytes.get(100).toInt() and 255
        assertNull(normalizer.normalize(FloatArray(256) { 0.5f }, color, 3))
        val changed = base.copyOf().apply { this[100] = 0.99f }
        val next = requireNotNull(normalizer.normalize(changed, color, 3))
        assertFalse(next.startsShot)
        val after = next.bytes.get(100).toInt() and 255
        assertTrue(after > before && after - before <= 26)
    }

    @Test
    fun genuineCutsAndSeeksStartNewDepthRatherThanMixingShots() {
        val normalizer = StereoDepthNormalizer(16, 16, 16, 16)
        val depth = FloatArray(256) { it / 255f }
        normalizer.normalize(depth, solidRgba(30), 0)
        assertTrue(requireNotNull(normalizer.normalize(depth.reversedArray(), solidRgba(240), 0)).startsShot)
        assertTrue(requireNotNull(normalizer.normalize(depth, solidRgba(240), 1)).startsShot)
    }

    private fun solidRgba(light: Int): ByteBuffer =
        ByteBuffer.wrap(ByteArray(16 * 16 * 4) { if (it % 4 == 3) -1 else light.toByte() })
}
