package com.example.kazumispatial.p66caffa2.content

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Surface
import androidx.annotation.MainThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.graphics.createBitmap
import com.pico.spatial.core.math.Color4
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val SAMPLE_WIDTH = 12
private const val SAMPLE_HEIGHT = 8
private const val SAMPLE_INTERVAL_MS = 250L
private const val SAMPLE_TIMEOUT_MS = 1_200L
private const val MAX_MISSED_SAMPLES = 8
private const val MAX_FRAME_TINT = 0.045f
private const val MAX_COLOR_STEP = 0.005f
private const val COLOR_SETTLED_DELTA = 0.0002f

internal data class CinemaAmbientTint(val red: Float, val green: Float, val blue: Float) {
    fun asColor4() = Color4(red, green, blue, 1f)

    fun toward(target: CinemaAmbientTint) = CinemaAmbientTint(
        moveChannel(red, target.red),
        moveChannel(green, target.green),
        moveChannel(blue, target.blue),
    )

    companion object {
        val Neutral = CinemaAmbientTint(0.009f, 0.010f, 0.013f)

        private fun moveChannel(current: Float, target: Float): Float {
            val difference = target - current
            if (abs(difference) <= COLOR_SETTLED_DELTA) return target
            return current + (difference * 0.35f).coerceIn(-MAX_COLOR_STEP, MAX_COLOR_STEP)
        }
    }
}

private val srgbToLinear = FloatArray(256) { value ->
    val srgb = value / 255f
    if (srgb <= 0.04045f) srgb / 12.92f else ((srgb + 0.055f) / 1.055f).pow(2.4f)
}

internal fun cinemaAmbientTintFromArgb(pixels: IntArray): CinemaAmbientTint {
    val neutral = CinemaAmbientTint.Neutral
    if (pixels.isEmpty()) return neutral
    var red = 0f
    var green = 0f
    var blue = 0f
    for (pixel in pixels) {
        red += srgbToLinear[(pixel ushr 16) and 0xff]
        green += srgbToLinear[(pixel ushr 8) and 0xff]
        blue += srgbToLinear[pixel and 0xff]
    }
    val gain = MAX_FRAME_TINT / pixels.size
    return CinemaAmbientTint(neutral.red + red * gain, neutral.green + green * gain, neutral.blue + blue * gain)
}

internal class CinemaAmbientLightState {
    private var tint = CinemaAmbientTint.Neutral
    var color by mutableStateOf(tint.asColor4())
        private set
    var unavailable by mutableStateOf(false)
        private set

    internal fun approach(target: CinemaAmbientTint) {
        val next = tint.toward(target)
        if (next == tint) return
        tint = next
        color = next.asColor4()
    }

    internal suspend fun fallBack() {
        unavailable = true
        while (tint != CinemaAmbientTint.Neutral) {
            delay(SAMPLE_INTERVAL_MS)
            approach(CinemaAmbientTint.Neutral)
        }
    }
}

/** The caller marks canSample only after the current media renders to this output Surface. */
@Composable
internal fun rememberCinemaAmbientLight(
    enabled: Boolean,
    canSample: Boolean,
    surface: Surface?,
    mediaKey: Long,
): CinemaAmbientLightState {
    val sampler = remember { CinemaAmbientPixelSampler() }
    val state = remember(enabled, surface, mediaKey) { CinemaAmbientLightState() }
    val latestCanSample by rememberUpdatedState(canSample)
    DisposableEffect(sampler) {
        onDispose(sampler::close)
    }
    LaunchedEffect(state) {
        if (!enabled || surface == null) return@LaunchedEffect
        var missedSamples = 0
        while (true) {
            if (!latestCanSample) snapshotFlow { latestCanSample }.first { it }
            val sample = withTimeoutOrNull(SAMPLE_TIMEOUT_MS) { sampler.sample(surface) }
            if (latestCanSample) {
                when (sample) {
                    is CinemaAmbientSample.Frame -> {
                        missedSamples = 0
                        state.approach(sample.tint)
                    }
                    CinemaAmbientSample.Retry -> missedSamples++
                    CinemaAmbientSample.Unsupported, null -> break
                }
                if (missedSamples >= MAX_MISSED_SAMPLES) break
            }
            delay(SAMPLE_INTERVAL_MS)
        }
        state.fallBack()
    }
    return state
}

internal sealed interface CinemaAmbientSample {
    data class Frame(val tint: CinemaAmbientTint) : CinemaAmbientSample
    data object Retry : CinemaAmbientSample
    data object Unsupported : CinemaAmbientSample
}

/** Main-thread reader with a single destination Bitmap, even across cancelled requests. */
internal class CinemaAmbientPixelSampler : AutoCloseable {
    private val callbackHandler by lazy { Handler(Looper.getMainLooper()) }
    private val pixels = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)
    private var bitmap: Bitmap? = null
    private var pending: CompletableDeferred<CinemaAmbientSample>? = null
    private var closed = false

    @MainThread
    suspend fun sample(surface: Surface): CinemaAmbientSample {
        while (true) {
            val earlier = pending ?: break
            earlier.join()
        }
        if (closed || !surface.isValid) return CinemaAmbientSample.Unsupported
        val result = CompletableDeferred<CinemaAmbientSample>()
        pending = result

        fun finish(sample: CinemaAmbientSample) {
            pending = null
            if (closed) recycleBitmap()
            result.complete(sample)
        }

        try {
            val destination = bitmap ?: createBitmap(SAMPLE_WIDTH, SAMPLE_HEIGHT, Bitmap.Config.ARGB_8888)
                .also { bitmap = it }
            PixelCopy.request(surface, destination, callback@{ status ->
                if (pending !== result) return@callback
                val sample = try {
                    when {
                        closed -> CinemaAmbientSample.Unsupported
                        status == PixelCopy.SUCCESS -> readTint(destination)
                        status == PixelCopy.ERROR_SOURCE_NO_DATA || status == PixelCopy.ERROR_TIMEOUT ||
                            status == PixelCopy.ERROR_UNKNOWN -> CinemaAmbientSample.Retry
                        else -> CinemaAmbientSample.Unsupported
                    }
                } catch (_: RuntimeException) {
                    CinemaAmbientSample.Unsupported
                }
                finish(sample)
            }, callbackHandler)
        } catch (_: RuntimeException) {
            finish(CinemaAmbientSample.Unsupported)
        }
        return result.await()
    }

    private fun readTint(destination: Bitmap): CinemaAmbientSample {
        return try {
            destination.getPixels(pixels, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT)
            CinemaAmbientSample.Frame(cinemaAmbientTintFromArgb(pixels))
        } finally {
            pixels.fill(0)
            destination.eraseColor(0)
        }
    }

    @MainThread
    override fun close() {
        closed = true
        // PixelCopy is not cancellable. Keep its destination alive until its callback returns.
        if (pending == null) recycleBitmap()
    }

    private fun recycleBitmap() {
        bitmap?.recycle()
        bitmap = null
    }
}
