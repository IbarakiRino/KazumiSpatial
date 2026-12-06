// SPDX-License-Identifier: GPL-3.0-only
package com.example.kazumispatial.p66caffa2.video

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.MainThread
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TAG = "KazumiStereo"
private const val INFERENCE_INTERVAL_NS = 60_000_000L
private const val STALE_READBACK_NS = 70_000_000L
private const val MAX_RELEASE_WAIT_NS = 90_000_000L

internal fun stereoWaitForReleaseMs(scheduledNs: Long?, nowNs: Long): Long {
    if (scheduledNs == null) return 0
    val aheadNs = scheduledNs - nowNs
    return if (aheadNs in 1L..MAX_RELEASE_WAIT_NS) (aheadNs + 999_999L) / 1_000_000L else 0
}

private const val DEPTH_BLEND_NS = 45_000_000L

/**
 * Receives the decoder's existing clocked output, then renders an SBS frame immediately.
 * Only one capture or inference can be in flight. Unavailable depth produces equal eye images.
 */
internal class StereoVideoRenderer @MainThread constructor(
    context: Context,
    private val onInputReady: (Surface) -> Unit,
    private val onFirstOutputFrame: (Surface) -> Unit,
    private val onFailure: (String) -> Unit,
    private val onTimingSample: (presentationTimeUs: Long, afterSwapNs: Long, scheduledReleaseNs: Long) -> Unit =
        { _, _, _ -> },
) {
    private data class Metadata(val mediaUs: Long, val releaseNs: Long)
    private data class Frame(val timestamp: Long, val arrival: Long, val epoch: Int, val metadata: Metadata?)
    private data class ModelSize(val width: Int, val height: Int, val depthWidth: Int, val depthHeight: Int)

    private val main = Handler(Looper.getMainLooper())
    private val renderThread = HandlerThread("KazumiStereoGL").apply { start() }
    private val depthThread = HandlerThread("KazumiStereoDepth").apply { start() }
    private val render = Handler(renderThread.looper)
    private val depth = Handler(depthThread.looper)
    private val closed = AtomicBoolean()
    private val revision = AtomicInteger()
    private val timeline = AtomicInteger()
    private val metadataLock = Any()
    private val metadata = ArrayDeque<Metadata>(48)
    private val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val releaseCallbacks = mutableListOf<() -> Unit>()
    private var released = false

    // Inference-thread ownership.
    private var model: StereoDepthModel? = null
    private var normalizer: StereoDepthNormalizer? = null

    // Render-thread ownership.
    private val egl = Anime4kEgl()
    private var gl: StereoGlPipeline? = null
    private var inputTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var destination: Surface? = null
    private var boundRevision = 0
    private var sourceWidth = 0
    private var sourceHeight = 0
    private val transform = FloatArray(16)
    private var epoch = 0
    private var currentFrame: Frame? = null
    private var currentDepth: Frame? = null
    private val disparity = StereoDisparityEnvelope()
    private var depthUploadedAtNs = 0L
    // A depth arriving during paused playback may render the same frame once more.
    private var lastCountedFrame: Frame? = null
    private var modelSize: ModelSize? = null
    private var pixels: ByteBuffer? = null
    private var pending: Frame? = null
    private var inferenceRunning = false
    private var lastRequested = 0L
    private var depthBearingOutput = false
    private var eyeChecks = 0
    private var lastEyeCheck = 0L
    private var failed = false

    private var lastInferenceMs = 0L
    private var statsStart = 0L
    private var statsFrameCount = 0
    private var statsStereoCount = 0
    private var lastTimingSample = 0L
    private val readback = Runnable { pollReadback() }
    private val consume = Runnable { consumeFrame() }
    private val present = Runnable { presentCurrent() }

    init {
        render.post {
            attempt("egl initialization") {
                egl.initialize()
                val pipeline = StereoGlPipeline().also { gl = it }
                pipeline.initialize()
                val texture = SurfaceTexture(pipeline.externalTexture).also { inputTexture = it }
                texture.setOnFrameAvailableListener({
                    render.removeCallbacks(consume)
                    render.post(consume)
                }, render)
                val surface = Surface(texture).also { inputSurface = it }
                main.post { if (!closed.get() && surface.isValid) onInputReady(surface) }
            }
        }
        val appContext = context.applicationContext
        depth.post {
            if (!closed.get()) {
                try {
                    val loaded = StereoDepthModel(appContext).also { model = it }
                    val size = ModelSize(loaded.inputWidth, loaded.inputHeight, loaded.outputWidth, loaded.outputHeight)
                    normalizer = StereoDepthNormalizer(size.width, size.height, size.depthWidth, size.depthHeight)
                    render.post {
                        attempt("inference buffer initialization") {
                            egl.useOffscreen()
                            gl?.setInferenceSize(size.width, size.height)
                            pixels = ByteBuffer.allocateDirect(size.width * size.height * 4).order(ByteOrder.nativeOrder())
                            modelSize = size
                            currentFrame?.let(::requestPrediction)
                        }
                    }
                } catch (failure: Exception) {
                    render.post { fail("model initialization", failure) }
                } catch (failure: LinkageError) {
                    render.post { fail("model initialization", failure) }
                }
            }
        }
    }

    /** Called by Media3 on its playback thread, before the frame reaches the decoder Surface. */
    fun recordFrameMetadata(presentationTimeUs: Long, releaseTimeNs: Long) {
        if (closed.get() || presentationTimeUs < 0 || releaseTimeNs <= 0) return
        synchronized(metadataLock) {
            metadata.addLast(Metadata(presentationTimeUs, releaseTimeNs))
            if (metadata.size > 48) metadata.removeFirst()
        }
    }

    @MainThread
    fun setSourceSize(width: Int, height: Int, @Suppress("UNUSED_PARAMETER") pixelWidthHeightRatio: Float = 1f) {
        render.post {
            attempt("source size") {
                if (width != sourceWidth || height != sourceHeight) {
                    if (sourceWidth != 0) {
                        synchronized(metadataLock) {
                            epoch = timeline.incrementAndGet()
                            metadata.clear()
                        }
                        clearFrames()
                    }
                    sourceWidth = width
                    sourceHeight = height
                    if (width > 0 && height > 0) inputTexture?.setDefaultBufferSize(width, height)
                }
            }
        }
    }

    @MainThread
    fun setOutput(surface: Surface?) {
        if (closed.get()) return
        val requested = revision.incrementAndGet()
        render.post {
            attempt("window binding", requested) {
                if (destination !== surface) {
                    egl.setOutput(surface)
                    destination = surface
                    eyeChecks = 0
                    lastEyeCheck = 0L
                }
                depthBearingOutput = false
                boundRevision = requested
                currentFrame?.let(::requestPrediction)
            }
            presentCurrent()
        }
    }

    @MainThread
    fun resetTimeline() {
        // Invalidate queued work before returning to a caller about to seek.
        synchronized(metadataLock) {
            timeline.incrementAndGet()
            metadata.clear()
        }
        render.post { attempt("timeline reset") { synchronizeTimeline() } }
    }

    @MainThread
    fun afterPendingOutputChange(action: () -> Unit) {
        when {
            released -> action()
            closed.get() -> releaseCallbacks += action
            else -> render.post { main.post { action() } }
        }
    }

    @MainThread
    fun close(completion: () -> Unit = {}) {
        if (released) {
            completion()
            return
        }
        releaseCallbacks += completion
        if (!closed.compareAndSet(false, true)) return
        depth.post {
            try {
                model?.close()
            } finally {
                depthThread.quit()
            }
        }
        render.post {
            try {
                render.removeCallbacks(readback)
                render.removeCallbacks(consume)
                render.removeCallbacks(present)
                inputTexture?.setOnFrameAvailableListener(null)
                inputSurface?.release()
                inputTexture?.release()
                if (egl.tryUseOffscreen()) gl?.release()
            } finally {
                egl.release()
                renderThread.quit()
                main.post {
                    released = true
                    val callbacks = releaseCallbacks.toList()
                    releaseCallbacks.clear()
                    callbacks.forEach { it() }
                }
            }
        }
    }

    private fun synchronizeTimeline() {
        val generation = timeline.get()
        if (epoch != generation) {
            epoch = generation
            clearFrames()
        }
    }

    private fun clearFrames() {
        render.removeCallbacks(present)
        if (pending != null) {
            egl.useOffscreen()
            gl?.discardInferencePixels()
            pending = null
            render.removeCallbacks(readback)
        }
        currentFrame = null
        currentDepth = null
        disparity.reset()
        depthUploadedAtNs = 0L
        lastCountedFrame = null
        lastRequested = 0L
        depthBearingOutput = false
    }

    private fun consumeFrame() {
        var waitingForPresentation = false
        attempt("decoder frame") {
            synchronizeTimeline()
            val waiting = currentFrame
            if (waiting != null && waiting !== lastCountedFrame && destination != null &&
                boundRevision == revision.get()
            ) {
                // Keep the already-latched frame until its intended release. Latching a newer
                // texture first could overwrite an early frame before it has been displayed.
                val delayMs = stereoWaitForReleaseMs(waiting.metadata?.releaseNs, System.nanoTime())
                if (delayMs > 0L) {
                    waitingForPresentation = true
                    render.removeCallbacks(consume)
                    render.postDelayed(consume, delayMs)
                    return@attempt
                }
                presentCurrent()
            }
            val texture = inputTexture ?: return@attempt
            egl.useOffscreen()
            texture.updateTexImage()
            texture.getTransformMatrix(transform)
            val stamp = texture.timestamp
            val now = System.nanoTime()
            val frame = Frame(stamp, now, epoch, findMetadata(stamp))
            currentFrame = frame
            requestPrediction(frame)
        }
        if (!waitingForPresentation) presentCurrent()
    }

    private fun findMetadata(stamp: Long): Metadata? {
        if (stamp <= 0L) return null
        synchronized(metadataLock) {
            val match = metadata.lastOrNull { abs(it.releaseNs - stamp) < 300_000L }
                ?: metadata.lastOrNull { abs(it.mediaUs * 1_000L - stamp) < 300_000L }
            return match
        }
    }

    private fun requestPrediction(frame: Frame) {
        if (destination == null || modelSize == null || pending != null || inferenceRunning ||
            frame.arrival - lastRequested < INFERENCE_INTERVAL_NS
        ) return
        egl.useOffscreen()
        checkNotNull(gl).requestInferencePixels(transform)
        lastRequested = frame.arrival
        pending = frame
        render.postDelayed(readback, 1)
    }

    private fun pollReadback() {
        attempt("inference readback") {
            synchronizeTimeline()
            val frame = pending ?: return@attempt
            val pipeline = checkNotNull(gl)
            egl.useOffscreen()
            if (System.nanoTime() - frame.arrival > STALE_READBACK_NS) {
                pipeline.discardInferencePixels()
                pending = null
                return@attempt
            }
            val buffer = checkNotNull(pixels)
            if (!pipeline.collectInferencePixels(buffer)) {
                render.postDelayed(readback, 2)
                return@attempt
            }
            pending = null
            inferenceRunning = true
            depth.post {
                if (closed.get()) return@post
                val start = System.nanoTime()
                try {
                    val prediction = checkNotNull(model).infer(buffer)
                    val normalized = checkNotNull(normalizer).normalize(prediction, buffer, frame.epoch)
                    val inferenceMs = (System.nanoTime() - start) / 1_000_000L
                    render.post { completePrediction(frame, normalized, inferenceMs) }
                } catch (failure: Exception) {
                    render.post { fail("depth inference", failure) }
                } catch (failure: LinkageError) {
                    render.post { fail("depth inference", failure) }
                }
            }
        }
    }

    private fun completePrediction(frame: Frame, normalized: StereoDepthMap?, inferenceMs: Long) {
        attempt("depth upload") {
            inferenceRunning = false
            synchronizeTimeline()
            if (frame.epoch != epoch) return@attempt
            lastInferenceMs = inferenceMs
            val shown = currentFrame ?: return@attempt
            if (normalized != null && depthAge(shown, frame) <= STEREO_MAX_DEPTH_AGE_NS) {
                val size = checkNotNull(modelSize)
                egl.useOffscreen()
                val startsShot = normalized.startsShot || currentDepth == null
                checkNotNull(gl).uploadDepth(normalized.bytes, size.depthWidth, size.depthHeight, startsShot)
                if (startsShot) disparity.reset()
                depthUploadedAtNs = System.nanoTime()
                currentDepth = frame
            }
            // Still images can get their first stereo result after playback pauses.
            if (System.nanoTime() - shown.arrival > 60_000_000L) presentCurrent()
        }
    }

    private fun depthAge(frame: Frame, sample: Frame): Long {
        if (frame.epoch != sample.epoch || frame.arrival < sample.arrival) return Long.MAX_VALUE
        val framePts = frame.metadata?.mediaUs
        val samplePts = sample.metadata?.mediaUs
        if (framePts != null && samplePts != null) {
            if (framePts < samplePts) return Long.MAX_VALUE
            return (framePts - samplePts) * 1_000L
        }
        if (frame.timestamp > 0L && sample.timestamp > 0L) {
            if (frame.timestamp < sample.timestamp) return Long.MAX_VALUE
            return frame.timestamp - sample.timestamp
        }
        return frame.arrival - sample.arrival
    }

    private fun presentCurrent() {
        if (closed.get() || failed) return
        val frame = currentFrame ?: return
        val output = destination ?: return
        val targetRevision = boundRevision
        if (targetRevision != revision.get() || epoch != timeline.get()) return
        render.removeCallbacks(present)
        val delayMs = stereoWaitForReleaseMs(frame.metadata?.releaseNs, System.nanoTime())
        if (delayMs > 0L) {
            render.postDelayed(present, delayMs)
            return
        }
        val pipeline = gl ?: return
        val age = currentDepth?.let { depthAge(frame, it) } ?: Long.MAX_VALUE
        val now = System.nanoTime()
        val strength = disparity.update(age, now)
        val depthBlend = ((now - depthUploadedAtNs).toFloat() / DEPTH_BLEND_NS).coerceIn(0f, 1f)
        attempt("stereo presentation", targetRevision) {
            val size = egl.useOutput()
            pipeline.present(size, transform, strength, depthBlend)
            val trueDepth = strength > 0f
            if (debug && trueDepth) checkEyes(pipeline, size)
            egl.swapOutput()
            val presentedAtNs = System.nanoTime()
            if (trueDepth && !depthBearingOutput) {
                depthBearingOutput = true
                main.post {
                    if (!closed.get() && targetRevision == revision.get() && frame.epoch == timeline.get()) {
                        onFirstOutputFrame(output)
                    }
                }
            }
            if (lastCountedFrame !== frame) {
                lastCountedFrame = frame
                reportFrame(frame, presentedAtNs, age, trueDepth, targetRevision)
            }
        }
    }

    private fun checkEyes(pipeline: StereoGlPipeline, size: Anime4kSize) {
        val now = System.nanoTime()
        if (eyeChecks >= 3 || now - lastEyeCheck < 400_000_000L) return
        eyeChecks++
        lastEyeCheck = now
        try {
            val (different, examined) = pipeline.sampleEyeDifference(size)
            if (different > 0) eyeChecks = 3
            Log.i(TAG, """{"event":"eye_check","different_pixels":$different,"sampled_pixels":$examined}""")
        } catch (_: Exception) {
            // This is a measurement only. A window readback is optional for playback.
            eyeChecks = 3
        }
    }

    private fun reportFrame(frame: Frame, now: Long, age: Long, stereo: Boolean, targetRevision: Int) {
        if (stereo && now - lastTimingSample >= 1_000_000_000L) {
            frame.metadata?.let { info ->
                lastTimingSample = now
                main.post {
                    if (!closed.get() && targetRevision == revision.get() && frame.epoch == timeline.get()) {
                        onTimingSample(info.mediaUs, now, info.releaseNs)
                    }
                }
            }
        }
        if (!debug) return
        if (statsStart == 0L || now - statsStart > 5_000_000_000L) {
            statsStart = now
            statsFrameCount = 0
            statsStereoCount = 0
        }
        statsFrameCount++
        if (stereo) statsStereoCount++
        val duration = now - statsStart
        if (duration >= 1_000_000_000L) {
            val framesPerSecond = (statsFrameCount * 1_000_000_000.0 / duration * 10).roundToInt() / 10.0
            val ageMs = if (age == Long.MAX_VALUE) null else age / 1_000_000L
            Log.i(
                TAG,
                """{"event":"stereo_metrics","output_fps":$framesPerSecond,"video_frames":$statsFrameCount,"depth_frames":$statsStereoCount,"inference_ms":$lastInferenceMs,"depth_age_ms":$ageMs,"video_pts_us":${frame.metadata?.mediaUs},"input_stamp_ns":${frame.timestamp}}""",
            )
            statsFrameCount = 0
            statsStereoCount = 0
            statsStart = now
        }
    }

    private inline fun attempt(stage: String, targetRevision: Int? = null, operation: () -> Unit) {
        if (closed.get() || failed) return
        try {
            operation()
        } catch (failure: Exception) {
            if (targetRevision != null) {
                egl.disconnectOutput()
                destination = null
                if (targetRevision != revision.get()) return
            }
            fail(stage, failure)
        }
    }

    private fun fail(stage: String, failure: Throwable) {
        if (closed.get() || failed) return
        failed = true
        egl.disconnectOutput()
        destination = null
        if (debug) Log.w(TAG, "Stereo $stage failed", failure)
        main.post { if (!closed.get()) onFailure(stage) }
    }
}
