package com.example.kazumispatial.p66caffa2.video

import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Anime4kRendererTest {
    @Test
    fun rendersLetterboxedLightweightFrameAcrossOutputHandoff() =
        assertFrameAcrossOutputHandoff(Anime4kProfile.Lightweight, letterbox = true)

    @Test
    fun rendersHighQualityFrameAcrossFullOutputHandoff() =
        assertFrameAcrossOutputHandoff(Anime4kProfile.HighQuality, letterbox = false)

    @Test
    fun sendsNativeFallbackToTheSameOutputWithoutChangingImageOrientation() =
        assertFrameAcrossOutputHandoff(
            Anime4kProfile.HighQuality, letterbox = true,
            sourceSize = Anime4kSize(1920, 960), expectedTier = Anime4kRenderTier.Native,
        )

    @Test
    fun restores1080pInSharedSpaceAndCinemaWithoutResizing() =
        assertFrameAcrossOutputHandoff(
            Anime4kProfile.HighQuality, letterbox = false,
            sourceSize = Anime4kSize(1920, 1080),
            outputSize = Anime4kSize(1920, 1080),
            expectedTier = Anime4kRenderTier.Restoration,
        )

    private fun assertFrameAcrossOutputHandoff(
        profile: Anime4kProfile,
        letterbox: Boolean,
        sourceSize: Anime4kSize = Anime4kSize(32, 16),
        outputSize: Anime4kSize = Anime4kSize(80, 80),
        expectedTier: Anime4kRenderTier = Anime4kRenderTier.Full,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.targetContext.assets
        val callbackThread = HandlerThread("Anime4KReadback").apply { start() }
        val handler = Handler(callbackThread.looper)
        val shared = ImageReader.newInstance(outputSize.width, outputSize.height, PixelFormat.RGBA_8888, 2)
        val cinema = ImageReader.newInstance(outputSize.width, outputSize.height, PixelFormat.RGBA_8888, 2)
        val sharedSurface = shared.surface
        val cinemaSurface = cinema.surface
        val sharedFrameReady = CountDownLatch(1)
        val cinemaFrameReady = CountDownLatch(1)
        shared.setOnImageAvailableListener({ sharedFrameReady.countDown() }, handler)
        cinema.setOnImageAvailableListener({ cinemaFrameReady.countDown() }, handler)
        val input = AtomicReference<Surface>()
        val renderTier = AtomicReference<Anime4kRenderTier>()
        val failure = AtomicReference<Anime4kFailure?>()
        val inputReady = CountDownLatch(1)
        val tierReady = CountDownLatch(1)
        val initialRouteReady = CountDownLatch(1)
        val oldOutputDetached = CountDownLatch(1)
        val released = CountDownLatch(1)
        var renderer: Anime4kRenderer? = null

        try {
            instrumentation.runOnMainSync {
                renderer = Anime4kRenderer(
                    readShaderAsset = { asset -> assets.open(asset).bufferedReader().use { it.readText() } },
                    onInputReady = { surface ->
                        input.set(surface)
                        inputReady.countDown()
                    },
                    onFailure = { reason ->
                        failure.set(reason)
                        inputReady.countDown()
                        sharedFrameReady.countDown()
                        cinemaFrameReady.countDown()
                        tierReady.countDown()
                    },
                    profile = profile,
                    letterboxOutput = letterbox,
                    onRenderTierChanged = {
                        renderTier.set(it)
                        tierReady.countDown()
                    },
                ).also {
                    it.setSourceSize(sourceSize.width, sourceSize.height)
                    it.setOutput(sharedSurface)
                    it.afterPendingOutputChange(initialRouteReady::countDown)
                }
            }
            assertTrue(inputReady.await(15, TimeUnit.SECONDS))
            assertTrue(initialRouteReady.await(15, TimeUnit.SECONDS))
            assertNull(failure.get())

            val source = checkNotNull(input.get())
            val canvas = source.lockCanvas(null)
            try {
                val paint = Paint().apply { color = Color.RED }
                val width = canvas.width.toFloat()
                val height = canvas.height.toFloat()
                assertEquals(sourceSize.width, canvas.width)
                assertEquals(sourceSize.height, canvas.height)
                canvas.drawRect(0f, 0f, width, height / 2f, paint)
                paint.color = Color.BLUE
                canvas.drawRect(0f, height / 2f, width, height, paint)
            } finally {
                source.unlockCanvasAndPost(canvas)
            }

            assertTrue(sharedFrameReady.await(15, TimeUnit.SECONDS))
            assertTrue(tierReady.await(15, TimeUnit.SECONDS))
            assertNull(failure.get())
            assertEquals(expectedTier, renderTier.get())
            checkNotNull(shared.acquireLatestImage()).use { assertColorAndAspect(it, letterbox) }

            instrumentation.runOnMainSync {
                checkNotNull(renderer).setOutput(cinemaSurface)
                checkNotNull(renderer).afterPendingOutputChange(oldOutputDetached::countDown)
            }
            assertTrue(oldOutputDetached.await(15, TimeUnit.SECONDS))
            assertTrue(cinemaFrameReady.await(15, TimeUnit.SECONDS))
            assertNull(failure.get())
            checkNotNull(cinema.acquireLatestImage()).use { assertColorAndAspect(it, letterbox) }
            assertTrue(source.isValid)
        } finally {
            instrumentation.runOnMainSync {
                renderer?.close(released::countDown)
            }
            try {
                if (renderer != null) assertTrue(released.await(15, TimeUnit.SECONDS))
            } finally {
                cinema.close()
                shared.close()
                callbackThread.quitSafely()
            }
        }
    }

    private fun assertColorAndAspect(image: Image, letterbox: Boolean) {
        val plane = image.planes.single()
        val centerX = image.width / 2
        fun channel(x: Int, y: Int, offset: Int): Int =
            plane.buffer.get(plane.rowStride * y + plane.pixelStride * x + offset).toInt() and 0xff

        assertTrue(channel(centerX, image.height * 3 / 10, 0) > 200)
        assertTrue(channel(centerX, image.height * 3 / 10, 2) < 40)
        assertTrue(channel(centerX, image.height * 7 / 10, 0) < 40)
        assertTrue(channel(centerX, image.height * 7 / 10, 2) > 200)
        if (letterbox) {
            for (component in 0..2) {
                assertTrue(channel(centerX, 4, component) < 10)
                assertTrue(channel(centerX, image.height - 4, component) < 10)
            }
        } else {
            assertTrue(channel(centerX, 4, 0) > 200)
            assertTrue(channel(centerX, image.height - 4, 2) > 200)
        }
    }
}
