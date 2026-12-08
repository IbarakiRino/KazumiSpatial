package com.example.kazumispatial.p66caffa2.video

import android.content.Context
import android.util.Log
import android.view.Surface
import androidx.media3.common.VideoSize

private const val DISPLAY_PREFERENCES = "playback_display"
private const val ANIME4K_ENABLED = "anime4k_enabled"
private const val ANIME4K_PROFILE = "anime4k_profile"
private const val ORIGINAL_QUALITY = "Original"
private const val MAX_ANIME4K_SOURCE_PIXELS = 1920L * 1080

// PICO's emulator can run GLES3 despite advertising GLES2. Opening an EGL context
// on demand is the authoritative compatibility check.
internal fun isAnime4kAvailable(context: Context): Boolean = runCatching {
    context.assets.open("shaders/Anime4K_Clamp_Highlights.glsl").close()
}.isSuccess

internal fun anime4kProfile(context: Context): Anime4kProfile? {
    if (!isAnime4kAvailable(context)) return null
    val settings = context.getSharedPreferences(DISPLAY_PREFERENCES, Context.MODE_PRIVATE)
    return when (val profile = settings.getString(ANIME4K_PROFILE, null)) {
        null -> Anime4kProfile.Lightweight.takeIf { settings.getBoolean(ANIME4K_ENABLED, false) }
        else -> Anime4kProfile.entries.firstOrNull { it.name == profile }
    }
}

internal fun saveAnime4kProfile(context: Context, profile: Anime4kProfile?) {
    context.getSharedPreferences(DISPLAY_PREFERENCES, Context.MODE_PRIVATE).edit()
        .putString(ANIME4K_PROFILE, profile?.name ?: ORIGINAL_QUALITY)
        .remove(ANIME4K_ENABLED)
        .apply()
}

internal enum class StereoPlaybackState { Off, WarmingUp, Active, Unsupported, Failed }
internal enum class Anime4kPlaybackState {
    Off, Preparing, Active, Limited, Restored, SmoothOriginal, PausedForStereo, Unsupported, Unnecessary, Failed,
}

/** One decoder feeds either a direct surface or the currently selected GPU effect. */
internal class Anime4kPlaybackOutput(
    private val context: Context,
    private val setDecoderSurface: (Surface?) -> Unit,
    private val onFirstOutputFrame: () -> Unit,
    private val onStereoState: (StereoPlaybackState) -> Unit = {},
    private val onStereoTiming: (Long, Long, Long) -> Unit = { _, _, _ -> },
    private val onAnime4kState: (Anime4kPlaybackState) -> Unit = {},
) : AutoCloseable {
    private sealed interface Effect {
        data class Upscale(val profile: Anime4kProfile) : Effect
        data object Stereo : Effect
    }

    private class Renderer(
        val effect: Effect,
        val setSize: (VideoSize) -> Unit,
        val setOutput: (Surface?) -> Unit,
        val resetTimeline: () -> Unit,
        val afterOutputChange: (() -> Unit) -> Unit,
        val close: (() -> Unit) -> Unit,
    )

    private var output: Surface? = null
    private var applyStereoLayout: ((Boolean) -> Unit)? = null
    private var stereoLayout = false
    private var stereoRequested = false
    private var stereoHasDepth = false
    private var stereoFailed = false
    @Volatile private var stereoRenderer: StereoVideoRenderer? = null
    private var decoderSurface: Surface? = null
    private var renderer: Renderer? = null
    private var rendererInput: Surface? = null
    private var rendererOutput: Surface? = null
    private var closing = false
    private var closed = false
    private val upscaleSupported = isAnime4kAvailable(context)
    private var runtimeUpscaleUnsupported = false
    private var upscaleProfile = anime4kProfile(context)
    private var upscaleHasFrame = false
    private var upscaleRenderTier = Anime4kRenderTier.Full
    private var publishedUpscaleState = Anime4kPlaybackState.Off
    private var failedProfile: Anime4kProfile? = null
    private var clearSdrVideo: Boolean? = null
    private var size = VideoSize.UNKNOWN

    val decodingIntoRenderer: Boolean get() = rendererInput != null && decoderSurface === rendererInput

    fun setOutput(surface: Surface?, stereo: Boolean, layout: ((Boolean) -> Unit)?) {
        if (output !== surface) {
            output = surface
            stereoHasDepth = false
            upscaleHasFrame = false
            stereoLayout = false
            // Cinema's previous presentation may still be closing. Initialize the new route
            // independently and switch it to SBS only when the stereo renderer takes it.
            runCatching { layout?.invoke(false) }
        }
        applyStereoLayout = layout
        setStereoRequested(stereo)
    }

    fun setStereoRequested(requested: Boolean) {
        if (!requested && stereoRequested) stereoFailed = false
        stereoRequested = requested
        bindBestOutput()
    }

    fun setAnime4kProfile(profile: Anime4kProfile?) {
        if (upscaleProfile == profile && failedProfile == null) return
        upscaleProfile = profile
        failedProfile = null
        upscaleHasFrame = false
        bindBestOutput()
    }

    fun setVideoFormat(clearSdr: Boolean?) {
        clearSdrVideo = clearSdr
        bindBestOutput()
    }

    fun setVideoSize(size: VideoSize) {
        this.size = size
        bindBestOutput()
    }

    fun resetTimeline() {
        renderer?.resetTimeline?.invoke()
    }

    fun recordFrameMetadata(presentationTimeUs: Long, releaseTimeNs: Long) {
        stereoRenderer?.recordFrameMetadata(presentationTimeUs, releaseTimeNs)
    }

    fun resetVideo() {
        clearSdrVideo = null
        size = VideoSize.UNKNOWN
        stereoFailed = false
        stereoHasDepth = false
        failedProfile = null
        upscaleHasFrame = false
        resetTimeline()
        bindBestOutput()
    }

    fun releaseWindow(release: () -> Unit) {
        val current = renderer
        if (current == null) release() else current.afterOutputChange(release)
    }

    private fun desiredEffect(): Effect? {
        if (clearSdrVideo != true || size.width <= 0 || size.height <= 0) return null
        if (stereoRequested) return if (stereoFailed) null else Effect.Stereo
        if (!upscaleSupported || runtimeUpscaleUnsupported || exceedsUpscaleSourceBudget()) return null
        return upscaleProfile?.takeUnless { it == failedProfile }?.let { Effect.Upscale(it) }
    }

    private fun exceedsUpscaleSourceBudget(): Boolean = size.width.toLong() * size.height > MAX_ANIME4K_SOURCE_PIXELS

    private fun bindBestOutput() {
        if (closed) return
        publishStereoState()
        publishAnime4kState()
        if (closing) return
        val current = renderer
        val desired = desiredEffect()
        if (current != null && current.effect != desired) {
            closeRenderer(current)
            return
        }

        val input = rendererInput
        if (current == null || input == null) {
            setLayout(false)
            bindDecoder(output)
            if (current == null && output != null && desired != null) startRenderer(desired)
            return
        }

        current.setSize(size)
        if (!setLayout(current.effect == Effect.Stereo)) {
            stereoFailed = true
            stereoHasDepth = false
            publishStereoState()
            closeRenderer(current)
            return
        }
        bindDecoder(input)
        if (rendererOutput !== output) {
            rendererOutput = output
            current.setOutput(output)
        }
    }

    private fun setLayout(stereo: Boolean): Boolean {
        if (stereoLayout == stereo) return true
        val change = applyStereoLayout ?: return !stereo
        return try {
            change(stereo)
            stereoLayout = stereo
            true
        } catch (_: RuntimeException) {
            Log.w("KazumiVideoOutput", "Could not change the video material layout")
            false
        }
    }

    private fun publishStereoState() {
        onStereoState(
            when {
                !stereoRequested -> StereoPlaybackState.Off
                stereoFailed -> StereoPlaybackState.Failed
                clearSdrVideo == false -> StereoPlaybackState.Unsupported
                stereoHasDepth -> StereoPlaybackState.Active
                else -> StereoPlaybackState.WarmingUp
            },
        )
    }

    private fun publishAnime4kState() {
        val next = when {
            upscaleProfile == null -> Anime4kPlaybackState.Off
            stereoRequested -> Anime4kPlaybackState.PausedForStereo
            !upscaleSupported || runtimeUpscaleUnsupported || clearSdrVideo == false -> Anime4kPlaybackState.Unsupported
            exceedsUpscaleSourceBudget() -> Anime4kPlaybackState.Unnecessary
            upscaleProfile == failedProfile -> Anime4kPlaybackState.Failed
            upscaleHasFrame -> when (upscaleRenderTier) {
                Anime4kRenderTier.Full -> Anime4kPlaybackState.Active
                Anime4kRenderTier.Primary, Anime4kRenderTier.Compact -> Anime4kPlaybackState.Limited
                Anime4kRenderTier.Restoration -> Anime4kPlaybackState.Restored
                Anime4kRenderTier.Native -> Anime4kPlaybackState.SmoothOriginal
            }
            else -> Anime4kPlaybackState.Preparing
        }
        if (publishedUpscaleState != next) {
            publishedUpscaleState = next
            onAnime4kState(next)
        }
    }

    private fun startRenderer(effect: Effect) {
        lateinit var started: Renderer
        val onInput: (Surface) -> Unit = { surface ->
            if (renderer === started && !closing && !closed) {
                rendererInput = surface
                bindBestOutput()
            }
        }
        val onFirst: (Surface) -> Unit = { frameOutput ->
            if (!closed && !closing && renderer === started && output === frameOutput) {
                if (effect == Effect.Stereo) {
                    stereoHasDepth = true
                    publishStereoState()
                } else {
                    upscaleHasFrame = true
                    publishAnime4kState()
                }
                onFirstOutputFrame()
            }
        }
        val onFailure: (String) -> Unit = { reason ->
            if (renderer === started && !closing && !closed) {
                when (effect) {
                    is Effect.Upscale -> {
                        if (reason == Anime4kFailure.Unsupported.name) runtimeUpscaleUnsupported = true
                        failedProfile = effect.profile
                        upscaleHasFrame = false
                        publishAnime4kState()
                    }
                    Effect.Stereo -> {
                        stereoFailed = true
                        stereoHasDepth = false
                        publishStereoState()
                    }
                }
                Log.w("KazumiVideoOutput", "Switching to direct video output after $reason")
                closeRenderer(started)
            }
        }
        started = when (effect) {
            is Effect.Upscale -> {
                val upscale = Anime4kRenderer(
                    readShaderAsset = { asset -> context.assets.open(asset).bufferedReader().use { it.readText() } },
                    onInputReady = onInput,
                    onFailure = { onFailure(it.name) },
                    onFirstOutputFrame = onFirst,
                    profile = effect.profile,
                    letterboxOutput = false,
                    onRenderTierChanged = { tier ->
                        if (renderer === started && !closing && !closed) {
                            upscaleRenderTier = tier
                            publishAnime4kState()
                        }
                    },
                )
                Renderer(
                    effect, { upscale.setSourceSize(it.width, it.height, it.pixelWidthHeightRatio) },
                    upscale::setOutput, upscale::resetTiming, upscale::afterPendingOutputChange, upscale::close,
                )
            }
            Effect.Stereo -> {
                val stereo = StereoVideoRenderer(
                    context, onInput, onFirst, onFailure, onTimingSample = onStereoTiming,
                )
                stereoRenderer = stereo
                Renderer(
                    effect, { stereo.setSourceSize(it.width, it.height, it.pixelWidthHeightRatio) },
                    stereo::setOutput, stereo::resetTimeline, stereo::afterPendingOutputChange, stereo::close,
                )
            }
        }
        renderer = started
        started.setSize(size)
    }

    private fun bindDecoder(surface: Surface?) {
        if (decoderSurface === surface) return
        setDecoderSurface(surface)
        decoderSurface = surface
    }

    private fun closeRenderer(current: Renderer) {
        if (closing) return
        closing = true
        if (decodingIntoRenderer && !closed) bindDecoder(null)
        rendererInput = null
        rendererOutput = null
        stereoRenderer = null
        stereoHasDepth = false
        upscaleHasFrame = false
        current.close {
            if (renderer === current) {
                renderer = null
                closing = false
                bindBestOutput()
            }
        }
    }

    /** The caller releases the decoder before closing its outputs. */
    override fun close() {
        if (closed) return
        closed = true
        output = null
        applyStereoLayout = null
        decoderSurface = null
        stereoRenderer = null
        renderer?.let(::closeRenderer)
    }
}
