package com.example.kazumispatial.p66caffa2.video

import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.MainThread
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal enum class Anime4kFailure { Unsupported, Initialization, Input, Output }

/** A decoder writes to the same input Surface until the caller detaches it and closes this renderer. */
internal class Anime4kRenderer @MainThread constructor(
    readShaderAsset: (String) -> String,
    private val onInputReady: (Surface) -> Unit,
    private val onFailure: (Anime4kFailure) -> Unit,
    private val onFirstOutputFrame: (Surface) -> Unit = {},
    private val profile: Anime4kProfile = Anime4kProfile.Lightweight,
    private val letterboxOutput: Boolean = true,
    private val onRenderTierChanged: (Anime4kRenderTier) -> Unit = {},
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("KazumiAnime4K").apply { start() }
    private val worker = Handler(thread.looper)
    private val closed = AtomicBoolean(false)
    private val outputRevision = AtomicInteger(0)

    private var released = false
    private val releaseCallbacks = mutableListOf<() -> Unit>()

    // All state below this line belongs to the worker.
    private val egl = Anime4kEgl()
    private var pipeline: Anime4kGlPipeline? = null
    private var inputTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var sourceSize: Anime4kSourceSize? = null
    private val inputTransform = FloatArray(16)
    private var hasInputFrame = false
    private var needsProcessing = false
    private var processedDestinationSize: Anime4kSize? = null
    private var outputSurface: Surface? = null
    private var boundRevision = 0
    private var outputHasFrame = false
    private var failed = false
    private var frameQueuedAtNs: Long? = null
    private var inputBacklogged = false
    private var frameBudget = Anime4kFrameBudget()
    private var presentedTier: Anime4kRenderTier? = null

    private val consumeFrame = Runnable {
        val queuedAt = frameQueuedAtNs
        val backlogged = inputBacklogged
        frameQueuedAtNs = null
        inputBacklogged = false
        perform(Anime4kFailure.Input) {
            val texture = inputTexture ?: return@perform
            texture.updateTexImage()
            texture.getTransformMatrix(inputTransform)
            frameBudget.onFrameTimestamp(texture.timestamp)
            hasInputFrame = true
            needsProcessing = true
        }
        renderOutput(queuedAt, backlogged)
    }

    init {
        worker.post {
            perform(Anime4kFailure.Unsupported) { egl.initialize() }
            perform(Anime4kFailure.Initialization) {
                val gl = Anime4kGlPipeline().also { pipeline = it }
                gl.initialize(readShaderAsset, profile)
                val texture = SurfaceTexture(gl.externalTexture).also { inputTexture = it }
                texture.setOnFrameAvailableListener({
                    if (frameQueuedAtNs == null) {
                        frameQueuedAtNs = System.nanoTime()
                        worker.post(consumeFrame)
                    } else {
                        inputBacklogged = true
                    }
                }, worker)
                val surface = Surface(texture).also { inputSurface = it }
                main.post { if (!closed.get() && surface.isValid) onInputReady(surface) }
            }
        }
    }

    @MainThread
    fun setSourceSize(width: Int, height: Int, pixelWidthHeightRatio: Float = 1f) {
        worker.post {
            perform(Anime4kFailure.Input) {
                val previous = sourceSize
                val next = if (width > 0 && height > 0) {
                    Anime4kSourceSize(width, height, pixelWidthHeightRatio)
                } else {
                    null
                }
                if (next == previous) return@perform
                sourceSize = next
                val newDimensions = next?.width != previous?.width || next?.height != previous?.height
                if (newDimensions) {
                    if (next == null || previous != null) hasInputFrame = false
                    frameBudget = Anime4kFrameBudget()
                    needsProcessing = true
                    next?.let { inputTexture?.setDefaultBufferSize(it.width, it.height) }
                }
            }
            renderOutput()
        }
    }

    /** The caller keeps ownership of the output Surface. Passing null disconnects its EGL producer. */
    @MainThread
    fun setOutput(surface: Surface?) {
        if (closed.get()) return
        val revision = outputRevision.incrementAndGet()
        worker.post {
            perform(Anime4kFailure.Output, revision) {
                if (outputSurface !== surface) {
                    egl.setOutput(surface)
                    outputSurface = surface
                    outputHasFrame = false
                    presentedTier = null
                }
                boundRevision = revision
            }
            renderOutput()
        }
    }

    @MainThread
    fun resetTiming() {
        worker.post { frameBudget.resetTiming() }
    }

    /** Run on main after previously queued output changes have disconnected their old EGL windows. */
    @MainThread
    fun afterPendingOutputChange(callback: () -> Unit) {
        if (released) {
            callback()
        } else if (closed.get()) {
            releaseCallbacks += callback
        } else {
            worker.post { main.post { callback() } }
        }
    }

    /** Detach the decoder from its input before closing. The callback runs after EGL disconnects. */
    @MainThread
    override fun close() = close {}

    @MainThread
    fun close(afterRelease: () -> Unit) {
        if (released) {
            afterRelease()
            return
        }
        releaseCallbacks += afterRelease
        if (!closed.compareAndSet(false, true)) return
        worker.post {
            try {
                worker.removeCallbacks(consumeFrame)
                inputTexture?.setOnFrameAvailableListener(null)
                inputSurface?.release()
                inputTexture?.release()
                if (egl.tryUseOffscreen()) pipeline?.release()
            } finally {
                egl.release()
                thread.quit()
                main.post {
                    released = true
                    val callbacks = releaseCallbacks.toList()
                    releaseCallbacks.clear()
                    callbacks.forEach { it() }
                }
            }
        }
    }

    private fun renderOutput(frameQueuedAt: Long? = null, backlogged: Boolean = false) {
        if (!hasInputFrame) return
        val source = sourceSize ?: return
        val destination = outputSurface ?: return
        val revision = boundRevision
        if (revision != outputRevision.get()) return
        val gl = pipeline ?: return
        var requestedSize: Anime4kSize? = null
        perform(Anime4kFailure.Output, revision) { requestedSize = egl.useOutput() }
        val outputSize = requestedSize ?: return
        var configured = false
        if (needsProcessing || processedDestinationSize != outputSize) {
            perform(Anime4kFailure.Input) {
                configured = gl.process(source, outputSize, inputTransform, frameBudget.tierLimit)
                processedDestinationSize = outputSize
                needsProcessing = false
            }
        }
        perform(Anime4kFailure.Output, revision) {
            gl.present(source, outputSize, letterboxOutput)
            egl.swapOutput()
            val tier = checkNotNull(gl.renderTier)
            val tierChanged = presentedTier != tier
            val firstFrame = !outputHasFrame
            presentedTier = tier
            outputHasFrame = true
            if (tierChanged || firstFrame) {
                main.post {
                    if (!closed.get() && revision == outputRevision.get()) {
                        if (tierChanged) onRenderTierChanged(tier)
                        if (firstFrame) onFirstOutputFrame(destination)
                    }
                }
            }
            if (frameQueuedAt != null) {
                val elapsedNs = System.nanoTime() - frameQueuedAt
                if (frameBudget.onFrameRendered(tier, elapsedNs, configured, backlogged)) {
                    Log.i("KazumiAnime4K", "profile=$profile paced downgrade $tier -> ${frameBudget.tierLimit} " +
                        "queueToSwapMs=${elapsedNs / 1_000_000} frameIntervalMs=${frameBudget.frameIntervalNs / 1_000_000} " +
                        "coalescedInput=$backlogged")
                }
            }
        }
    }

    private inline fun perform(reason: Anime4kFailure, revision: Int? = null, action: () -> Unit) {
        if (closed.get() || failed) return
        try {
            action()
        } catch (failure: Exception) {
            egl.disconnectOutput()
            outputSurface = null
            if (revision != null && revision != outputRevision.get()) return
            failed = true
            Log.w("KazumiAnime4K", "GPU ${reason.name} failure: ${failure.message}")
            main.post { if (!closed.get()) onFailure(reason) }
        }
    }
}
