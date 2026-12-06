package com.example.kazumispatial.p66caffa2.content

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.media.ImageWriter
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Surface
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CinemaAmbientPixelSamplerTest {
    @Test
    fun readsSyntheticColorsAcrossSurfaceHandoffAndRejectsInvalidSurface() = runBlocking {
        val sampler = CinemaAmbientPixelSampler()
        try {
            createOutput().use { redOutput ->
                createOutput().use { blueOutput ->
                    val redSurface = redOutput.surface
                    val blueSurface = blueOutput.surface
                    ImageWriter.newInstance(redSurface, 1).use { redWriter ->
                        ImageWriter.newInstance(blueSurface, 1).use { blueWriter ->
                            redWriter.queueSolidColor(Color.RED)
                            blueWriter.queueSolidColor(Color.BLUE)
                            assertReadback(sampler, redSurface, blueSurface)
                        }
                    }

                    redSurface.release()
                    assertEquals(
                        CinemaAmbientSample.Unsupported,
                        withContext(Dispatchers.Main) { sampler.sample(redSurface) },
                    )
                }
            }
        } finally {
            withContext(Dispatchers.Main) { sampler.close() }
        }
    }

    private suspend fun assertReadback(sampler: CinemaAmbientPixelSampler, redSurface: Surface, blueSurface: Surface) {
        val platformRed = redSurface.copyCenterPixel()
        val platformBlue = blueSurface.copyCenterPixel()
        val red = sampler.readFrame(redSurface)
        val blue = withContext(Dispatchers.Main) {
            val discarded = async(start = CoroutineStart.UNDISPATCHED) { sampler.sample(redSurface) }
            discarded.cancel()
            sampler.readFrame(blueSurface)
        }

        val details = "PixelCopy red=$platformRed blue=$platformBlue, sampler red=$red blue=$blue"
        assertEquals(details, PixelCopy.SUCCESS, platformRed.status)
        assertEquals(details, PixelCopy.SUCCESS, platformBlue.status)
        assertTrue(details, Color.red(platformRed.argb) > 220 && Color.blue(platformRed.argb) < 35)
        assertTrue(details, Color.blue(platformBlue.argb) > 220 && Color.red(platformBlue.argb) < 35)
        assertTrue(details, red.red > red.blue + 0.025f)
        assertTrue(details, blue.blue > blue.red + 0.025f)
    }

    private suspend fun CinemaAmbientPixelSampler.readFrame(surface: Surface): CinemaAmbientTint =
        withTimeout(5_000L) {
            val sample = withContext(Dispatchers.Main) { sample(surface) }
            check(sample is CinemaAmbientSample.Frame) { "PixelCopy did not return a frame: $sample" }
            sample.tint
        }

    private fun createOutput(): ImageReader = ImageReader.newInstance(
        32,
        32,
        PixelFormat.RGBA_8888,
        1,
        HardwareBuffer.USAGE_CPU_READ_OFTEN or HardwareBuffer.USAGE_CPU_WRITE_OFTEN or
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE,
    )

    private fun ImageWriter.queueSolidColor(color: Int) {
        dequeueInputImage().use { image ->
            val plane = image.planes.single()
            assertEquals(4, plane.pixelStride)
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    val offset = y * plane.rowStride + x * plane.pixelStride
                    plane.buffer.put(offset, Color.red(color).toByte())
                    plane.buffer.put(offset + 1, Color.green(color).toByte())
                    plane.buffer.put(offset + 2, Color.blue(color).toByte())
                    plane.buffer.put(offset + 3, Color.alpha(color).toByte())
                }
            }
            queueInputImage(image)
        }
    }

    private data class PixelReadback(val status: Int, val argb: Int) {
        override fun toString(): String = "status=$status argb=%08x".format(argb)
    }

    private suspend fun Surface.copyCenterPixel(): PixelReadback {
        val destination = createBitmap(12, 8, Bitmap.Config.ARGB_8888)
        val readback = CompletableDeferred<PixelReadback>()
        try {
            PixelCopy.request(this, destination, { status ->
                try {
                    readback.complete(PixelReadback(status, destination.getPixel(6, 4)))
                } finally {
                    destination.recycle()
                }
            }, Handler(Looper.getMainLooper()))
        } catch (failure: RuntimeException) {
            destination.recycle()
            throw failure
        }
        return withTimeout(5_000L) { readback.await() }
    }
}
