package com.example.kazumispatial.p66caffa2.video

import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES30 as GL
import android.util.Log
import kotlin.math.roundToInt

internal data class Anime4kSize(val width: Int, val height: Int)
internal data class Anime4kSourceSize(val width: Int, val height: Int, val pixelWidthHeightRatio: Float) {
    val aspectRatio: Double
        get() {
            val pixelRatio = pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
            return width.toDouble() / height * pixelRatio
        }
}

/** OpenGL ES passes for SDR images. One context owns all GL handles. */
internal class Anime4kGlPipeline {
    var externalTexture = 0
        private set
    private var vertexArray = 0
    private var copyProgram = 0
    private var copyTransform = -1
    private var presentProgram = 0
    private val effectPrograms = mutableMapOf<Anime4kFragmentPass, Int>()
    private lateinit var fragments: List<Anime4kFragmentPass>
    private lateinit var restoration: List<Anime4kFragmentPass>
    private lateinit var profile: Anime4kProfile
    private var vertexShader = 0
    private var framePlan: Anime4kPlan? = null
    private var workingSize: Triple<Anime4kSize, Anime4kSize, Anime4kRenderTier>? = null
    private var targets = emptyArray<Target?>()
    private val textureLimits = IntArray(2)
    private val passthroughTransform = FloatArray(16)
    val renderTier: Anime4kRenderTier? get() = framePlan?.tier

    fun initialize(readAsset: (String) -> String, profile: Anime4kProfile) {
        this.profile = profile
        fragments = Anime4kUpscale.fragmentPasses(profile, readAsset)
        restoration = Anime4kUpscale.lightRestorationPasses(fragments, readAsset)
        GL.glGetIntegerv(GL.GL_MAX_TEXTURE_IMAGE_UNITS, textureLimits, 0)
        check(textureLimits[0] >= fragments.maxOf { it.inputTextures.size })
        vertexShader = compile(GL.GL_VERTEX_SHADER, Anime4kUpscale.vertexShader)
        copyProgram = link(vertexShader, COPY_EXTERNAL_FRAGMENT)
        bindSampler(copyProgram, "sourceTexture", 0)
        copyTransform = GL.glGetUniformLocation(copyProgram, "sourceTransform")
        check(copyTransform >= 0)
        presentProgram = link(vertexShader, PRESENT_FRAGMENT)
        bindSampler(presentProgram, "sourceTexture", 0)

        vertexArray = generate(GL::glGenVertexArrays)
        GL.glBindVertexArray(vertexArray)
        externalTexture = generate(GL::glGenTextures)
        GL.glBindTexture(GL_TEXTURE_EXTERNAL_OES, externalTexture)
        setSamplerParameters(GL_TEXTURE_EXTERNAL_OES, GL.GL_LINEAR)
        GL.glGetIntegerv(GL.GL_MAX_TEXTURE_SIZE, textureLimits, 0)
        val maxTexture = textureLimits[0]
        GL.glGetIntegerv(GL.GL_MAX_VIEWPORT_DIMS, textureLimits, 0)
        textureLimits[0] = minOf(textureLimits[0], maxTexture)
        textureLimits[1] = minOf(textureLimits[1], maxTexture)
        checkGl()
    }

    fun process(
        source: Anime4kSourceSize,
        destination: Anime4kSize,
        transform: FloatArray,
        tierLimit: Anime4kRenderTier,
    ): Boolean {
        val previousPlan = framePlan
        val renderGraph = ensureTargets(source, destination, tierLimit)
        if (renderTier == Anime4kRenderTier.Native) {
            transform.copyInto(passthroughTransform)
            return previousPlan !== framePlan
        }
        beginPass(copyProgram, target(0))
        GL.glUniformMatrix4fv(copyTransform, 1, false, transform, 0)
        bindTexture(0, GL_TEXTURE_EXTERNAL_OES, externalTexture)
        draw()

        for (pass in renderGraph.passes) {
            beginPass(effectPrograms.getValue(pass.fragment), target(pass.output))
            pass.inputs.forEachIndexed { index, slot ->
                bindTexture(index, GL.GL_TEXTURE_2D, target(slot).texture)
            }
            draw()
        }
        checkGl()
        return previousPlan !== framePlan
    }

    fun present(source: Anime4kSourceSize, destination: Anime4kSize, letterbox: Boolean) {
        val content = if (letterbox) fitAnime4kImage(source, destination) else destination
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, 0)
        if (content != destination) {
            GL.glClearColor(0f, 0f, 0f, 1f)
            GL.glClear(GL.GL_COLOR_BUFFER_BIT)
        }
        GL.glViewport(
            (destination.width - content.width) / 2,
            (destination.height - content.height) / 2,
            content.width,
            content.height,
        )
        val plan = checkNotNull(framePlan)
        if (plan.tier == Anime4kRenderTier.Native) {
            // The copy and present shaders use the same texture orientation, so
            // the decoder texture can be sampled directly without an offscreen pass.
            GL.glUseProgram(copyProgram)
            GL.glUniformMatrix4fv(copyTransform, 1, false, passthroughTransform, 0)
            bindTexture(0, GL_TEXTURE_EXTERNAL_OES, externalTexture)
        } else {
            GL.glUseProgram(presentProgram)
            bindTexture(0, GL.GL_TEXTURE_2D, target(plan.graph.output).texture)
        }
        draw()
        checkGl()
    }

    fun release() {
        releaseTargets()
        effectPrograms.values.forEach { GL.glDeleteProgram(it) }
        GL.glDeleteProgram(copyProgram)
        GL.glDeleteProgram(presentProgram)
        GL.glDeleteShader(vertexShader)
        GL.glDeleteTextures(1, intArrayOf(externalTexture), 0)
        GL.glDeleteVertexArrays(1, intArrayOf(vertexArray), 0)
    }

    private fun ensureTargets(
        source: Anime4kSourceSize,
        destination: Anime4kSize,
        tierLimit: Anime4kRenderTier,
    ): Anime4kRenderGraph {
        val input = Anime4kSize(source.width, source.height)
        val limits = Anime4kSize(textureLimits[0], textureLimits[1])
        check(input.width in 1..limits.width && input.height in 1..limits.height)
        val fitted = fitAnime4kImage(source, destination)
        // A learned 2x hook may briefly overshoot its viewport before AutoDownscale runs.
        val scale = minOf(1.0, minOf(3840, limits.width / 2).toDouble() / fitted.width,
            minOf(3840, limits.height / 2).toDouble() / fitted.height)
        val planned = Anime4kSize((fitted.width * scale).roundToInt().coerceAtLeast(1),
            (fitted.height * scale).roundToInt().coerceAtLeast(1))
        val size = Triple(input, planned, tierLimit)
        if (size == workingSize) return checkNotNull(framePlan).graph
        releaseTargets()
        val nextPlan = planAnime4kFrame(fragments, restoration, input, planned, limits, tierLimit)
        val renderGraph = nextPlan.graph
        try {
            if (nextPlan.tier != Anime4kRenderTier.Native) {
                targets = arrayOfNulls(renderGraph.targets.size)
                renderGraph.targets.forEachIndexed { index, spec ->
                    val format = if (spec.kind == Anime4kTargetKind.Input) GL.GL_RGBA8 else GL.GL_RGBA16F
                    val sampling = if (spec.kind == Anime4kTargetKind.Feature) GL.GL_NEAREST else GL.GL_LINEAR
                    targets[index] = createTarget(spec.size.width, spec.size.height, format, sampling)
                }
            }
            for (fragment in renderGraph.passes.map { it.fragment }.distinct()) {
                effectPrograms.getOrPut(fragment) {
                    val program = link(vertexShader, fragment.glsl)
                    for ((unit, texture) in fragment.inputTextures.withIndex()) {
                        // AutoDownscale uses NATIVE's dimensions in metadata, not its texels in GLES.
                        bindSampler(program, Anime4kUpscale.samplerUniform(texture), unit, allowUnused = true)
                    }
                    program
                }
            }
            framePlan = nextPlan
            workingSize = size
            val output = renderGraph.targets[renderGraph.output].size
            val stages = renderGraph.passes.map { it.fragment.asset.substringAfterLast('/') }.distinct()
            Log.i("KazumiAnime4K", "profile=$profile input=${input.width}x${input.height} " +
                "viewport=${planned.width}x${planned.height} output=${output.width}x${output.height} " +
                "passes=${renderGraph.passes.size} tier=${nextPlan.tier} stages=${stages.joinToString(",")}")
            return renderGraph
        } catch (failure: RuntimeException) {
            releaseTargets()
            throw failure
        }
    }

    private fun target(slot: Int): Target = checkNotNull(targets[slot])

    private fun releaseTargets() {
        targets.forEach { it?.close() }
        targets = emptyArray()
        framePlan = null
        workingSize = null
    }

    private fun beginPass(program: Int, target: Target) {
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, target.framebuffer)
        GL.glViewport(0, 0, target.width, target.height)
        GL.glUseProgram(program)
    }

    private fun createTarget(width: Int, height: Int, format: Int, sampling: Int): Target {
        val texture = generate(GL::glGenTextures)
        val framebuffer = try {
            generate(GL::glGenFramebuffers)
        } catch (failure: RuntimeException) {
            GL.glDeleteTextures(1, intArrayOf(texture), 0)
            throw failure
        }
        val target = Target(width, height, texture, framebuffer)
        try {
            GL.glBindTexture(GL.GL_TEXTURE_2D, target.texture)
            setSamplerParameters(GL.GL_TEXTURE_2D, sampling)
            GL.glTexStorage2D(GL.GL_TEXTURE_2D, 1, format, width, height)
            GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, target.framebuffer)
            GL.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, target.texture, 0)
            check(GL.glCheckFramebufferStatus(GL.GL_FRAMEBUFFER) == GL.GL_FRAMEBUFFER_COMPLETE)
            checkGl()
        } catch (error: RuntimeException) {
            target.close()
            throw error
        }
        return target
    }

    private class Target(val width: Int, val height: Int, val texture: Int, val framebuffer: Int) {
        fun close() {
            GL.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
            GL.glDeleteTextures(1, intArrayOf(texture), 0)
        }
    }

    private companion object {
        const val COPY_EXTERNAL_FRAGMENT = """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision highp float;
            uniform highp samplerExternalOES sourceTexture;
            uniform mat4 sourceTransform;
            in vec2 imagePosition;
            out vec4 fragmentColor;

            void main() {
                vec2 uv = vec2(imagePosition.x, 1.0 - imagePosition.y);
                vec2 samplePosition = (sourceTransform * vec4(uv, 0.0, 1.0)).xy;
                fragmentColor = vec4(texture(sourceTexture, samplePosition).rgb, 1.0);
            }
        """

        const val PRESENT_FRAGMENT = """#version 300 es
            precision highp float;
            uniform highp sampler2D sourceTexture;
            in vec2 imagePosition;
            out vec4 fragmentColor;

            void main() {
                fragmentColor = vec4(texture(sourceTexture, vec2(imagePosition.x, 1.0 - imagePosition.y)).rgb, 1.0);
            }
        """

        fun generate(create: (Int, IntArray, Int) -> Unit): Int = IntArray(1).also { create(1, it, 0) }
            .single().also { check(it != 0) }

        fun compile(type: Int, source: String): Int {
            val shader = GL.glCreateShader(type)
            check(shader != 0)
            GL.glShaderSource(shader, source)
            GL.glCompileShader(shader)
            val status = IntArray(1)
            GL.glGetShaderiv(shader, GL.GL_COMPILE_STATUS, status, 0)
            if (status[0] != GL.GL_TRUE) {
                val reason = GL.glGetShaderInfoLog(shader)
                GL.glDeleteShader(shader)
                error("Anime4K GLES shader compilation failed: ${reason.take(500)}")
            }
            return shader
        }

        fun link(vertex: Int, source: String): Int {
            val fragment = compile(GL.GL_FRAGMENT_SHADER, source)
            try {
                val program = GL.glCreateProgram()
                check(program != 0)
                GL.glAttachShader(program, vertex)
                GL.glAttachShader(program, fragment)
                GL.glLinkProgram(program)
                val status = IntArray(1)
                GL.glGetProgramiv(program, GL.GL_LINK_STATUS, status, 0)
                if (status[0] != GL.GL_TRUE) {
                    val reason = GL.glGetProgramInfoLog(program)
                    GL.glDeleteProgram(program)
                    error("Anime4K GLES program linking failed: ${reason.take(500)}")
                }
                GL.glDetachShader(program, vertex)
                GL.glDetachShader(program, fragment)
                return program
            } finally {
                GL.glDeleteShader(fragment)
            }
        }

        fun bindSampler(program: Int, name: String, unit: Int, allowUnused: Boolean = false) {
            GL.glUseProgram(program)
            val uniform = GL.glGetUniformLocation(program, name)
            check(uniform >= 0 || allowUnused)
            if (uniform >= 0) GL.glUniform1i(uniform, unit)
        }

        fun setSamplerParameters(target: Int, sampling: Int) {
            GL.glTexParameteri(target, GL.GL_TEXTURE_MIN_FILTER, sampling)
            GL.glTexParameteri(target, GL.GL_TEXTURE_MAG_FILTER, sampling)
            GL.glTexParameteri(target, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE)
            GL.glTexParameteri(target, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE)
        }

        fun bindTexture(unit: Int, target: Int, texture: Int) {
            GL.glActiveTexture(GL.GL_TEXTURE0 + unit)
            GL.glBindTexture(target, texture)
        }

        fun draw() = GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3)

        fun checkGl() {
            check(GL.glGetError() == GL.GL_NO_ERROR)
        }
    }
}

internal fun fitAnime4kImage(source: Anime4kSourceSize, destination: Anime4kSize): Anime4kSize {
    val aspect = source.aspectRatio
    val widthAtFullHeight = destination.height * aspect
    return if (widthAtFullHeight <= destination.width) {
        Anime4kSize(widthAtFullHeight.roundToInt().coerceAtLeast(1), destination.height)
    } else {
        Anime4kSize(destination.width, (destination.width / aspect).roundToInt().coerceAtLeast(1))
    }
}
