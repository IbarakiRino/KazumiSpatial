// SPDX-License-Identifier: GPL-3.0-only
package com.example.kazumispatial.p66caffa2.video

import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES30 as GL
import java.nio.ByteBuffer

/** The decoder image remains on the GPU; only the low-resolution inference input is read back. */
internal class StereoGlPipeline {
    var externalTexture = 0
        private set
    private var vertexArray = 0
    private var resizeProgram = 0
    private var stereoProgram = 0
    private val depthTextures = IntArray(2)
    private var currentDepthTexture = 0
    private var hasPreviousDepth = false
    private val allocatedDepth = BooleanArray(2)
    private var smallTexture = 0
    private var smallFramebuffer = 0
    private var pixelBuffer = 0
    private var pixelFence = 0L
    private var inputWidth = 0
    private var inputHeight = 0
    private var depthWidth = 0
    private var depthHeight = 0
    private var resizeTransform = -1
    private var stereoTransform = -1
    private var stereoDisplacement = -1
    private var stereoDepthBlend = -1

    fun initialize() {
        vertexArray = generate(GL::glGenVertexArrays)
        GL.glBindVertexArray(vertexArray)
        externalTexture = generate(GL::glGenTextures)
        bind(GL.GL_TEXTURE0, GL_TEXTURE_EXTERNAL_OES, externalTexture)
        textureParameters(GL_TEXTURE_EXTERNAL_OES)

        val vertex = compile(GL.GL_VERTEX_SHADER, Anime4kUpscale.vertexShader)
        try {
            resizeProgram = link(vertex, RESIZE_FRAGMENT)
            stereoProgram = link(vertex, STEREO_FRAGMENT)
        } finally {
            GL.glDeleteShader(vertex)
        }
        resizeTransform = uniform(resizeProgram, "sourceTransform")
        stereoTransform = uniform(stereoProgram, "sourceTransform")
        stereoDisplacement = uniform(stereoProgram, "displacement")
        stereoDepthBlend = uniform(stereoProgram, "depthBlend")
        setSampler(resizeProgram, "sourceTexture", 0)
        setSampler(stereoProgram, "sourceTexture", 0)
        setSampler(stereoProgram, "depthTexture", 1)
        setSampler(stereoProgram, "previousDepthTexture", 2)
        for (index in depthTextures.indices) {
            depthTextures[index] = generate(GL::glGenTextures)
            bind(GL.GL_TEXTURE1, GL.GL_TEXTURE_2D, depthTextures[index])
            textureParameters(GL.GL_TEXTURE_2D)
            GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_R8, 1, 1, 0, GL.GL_RED, GL.GL_UNSIGNED_BYTE, null)
        }
        checkGl()
    }

    fun setInferenceSize(width: Int, height: Int) {
        check(smallTexture == 0 && width > 0 && height > 0)
        inputWidth = width
        inputHeight = height
        smallTexture = generate(GL::glGenTextures)
        bind(GL.GL_TEXTURE0, GL.GL_TEXTURE_2D, smallTexture)
        textureParameters(GL.GL_TEXTURE_2D)
        GL.glTexStorage2D(GL.GL_TEXTURE_2D, 1, GL.GL_RGBA8, width, height)
        smallFramebuffer = generate(GL::glGenFramebuffers)
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, smallFramebuffer)
        GL.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, smallTexture, 0)
        check(GL.glCheckFramebufferStatus(GL.GL_FRAMEBUFFER) == GL.GL_FRAMEBUFFER_COMPLETE)
        pixelBuffer = generate(GL::glGenBuffers)
        GL.glBindBuffer(GL.GL_PIXEL_PACK_BUFFER, pixelBuffer)
        GL.glBufferData(GL.GL_PIXEL_PACK_BUFFER, width * height * 4, null, GL.GL_STREAM_READ)
        GL.glBindBuffer(GL.GL_PIXEL_PACK_BUFFER, 0)
        checkGl()
    }

    fun requestInferencePixels(transform: FloatArray) {
        check(pixelFence == 0L && pixelBuffer != 0)
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, smallFramebuffer)
        GL.glViewport(0, 0, inputWidth, inputHeight)
        GL.glUseProgram(resizeProgram)
        GL.glUniformMatrix4fv(resizeTransform, 1, false, transform, 0)
        bind(GL.GL_TEXTURE0, GL_TEXTURE_EXTERNAL_OES, externalTexture)
        draw()
        GL.glBindBuffer(GL.GL_PIXEL_PACK_BUFFER, pixelBuffer)
        try {
            GL.glReadPixels(0, 0, inputWidth, inputHeight, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, 0)
            pixelFence = GL.glFenceSync(GL.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
            check(pixelFence != 0L)
            GL.glFlush()
        } finally {
            GL.glBindBuffer(GL.GL_PIXEL_PACK_BUFFER, 0)
        }
        checkGl()
    }

    /** A zero-timeout fence check keeps inference readback off the playback critical path. */
    fun collectInferencePixels(destination: ByteBuffer): Boolean {
        check(pixelFence != 0L)
        when (GL.glClientWaitSync(pixelFence, 0, 0L)) {
            GL.GL_TIMEOUT_EXPIRED -> return false
            GL.GL_ALREADY_SIGNALED, GL.GL_CONDITION_SATISFIED -> Unit
            else -> error("Stereo inference readback failed")
        }
        GL.glDeleteSync(pixelFence)
        pixelFence = 0L
        GL.glBindBuffer(GL.GL_PIXEL_PACK_BUFFER, pixelBuffer)
        try {
            val mapped = GL.glMapBufferRange(GL.GL_PIXEL_PACK_BUFFER, 0, inputWidth * inputHeight * 4, GL.GL_MAP_READ_BIT)
                as? ByteBuffer ?: error("Stereo inference buffer could not be mapped")
            try {
                destination.clear()
                destination.put(mapped)
                destination.flip()
            } finally {
                check(GL.glUnmapBuffer(GL.GL_PIXEL_PACK_BUFFER))
            }
        } finally {
            GL.glBindBuffer(GL.GL_PIXEL_PACK_BUFFER, 0)
        }
        checkGl()
        return true
    }

    fun discardInferencePixels() {
        if (pixelFence != 0L) {
            GL.glDeleteSync(pixelFence)
            pixelFence = 0L
            // The original GPU transfer may still be in flight. Orphan its storage
            // so a seek never makes a subsequent readback wait for that transfer.
            GL.glBindBuffer(GL.GL_PIXEL_PACK_BUFFER, pixelBuffer)
            GL.glBufferData(GL.GL_PIXEL_PACK_BUFFER, inputWidth * inputHeight * 4, null, GL.GL_STREAM_READ)
            GL.glBindBuffer(GL.GL_PIXEL_PACK_BUFFER, 0)
        }
    }

    fun uploadDepth(bytes: ByteBuffer, width: Int, height: Int, startsShot: Boolean) {
        val next = 1 - currentDepthTexture
        if (depthWidth != width || depthHeight != height) {
            allocatedDepth.fill(false)
            depthWidth = width
            depthHeight = height
        }
        hasPreviousDepth = !startsShot && allocatedDepth[currentDepthTexture]
        bind(GL.GL_TEXTURE1, GL.GL_TEXTURE_2D, depthTextures[next])
        GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 1)
        try {
            bytes.position(0)
            if (allocatedDepth[next]) {
                GL.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 0, width, height, GL.GL_RED, GL.GL_UNSIGNED_BYTE, bytes)
            } else {
                GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_R8, width, height, 0, GL.GL_RED, GL.GL_UNSIGNED_BYTE, bytes)
                allocatedDepth[next] = true
            }
        } finally {
            GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 4)
        }
        currentDepthTexture = next
        checkGl()
    }

    /** Each viewport is a squeezed eye image. The SDK restores its aspect on the cinema mesh. */
    fun present(destination: Anime4kSize, transform: FloatArray, separation: Float, depthBlend: Float) {
        val leftWidth = destination.width / 2
        val rightWidth = destination.width - leftWidth
        check(leftWidth > 0)
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, 0)
        GL.glUseProgram(stereoProgram)
        GL.glUniformMatrix4fv(stereoTransform, 1, false, transform, 0)
        bind(GL.GL_TEXTURE0, GL_TEXTURE_EXTERNAL_OES, externalTexture)
        bind(GL.GL_TEXTURE1, GL.GL_TEXTURE_2D, depthTextures[currentDepthTexture])
        bind(GL.GL_TEXTURE2, GL.GL_TEXTURE_2D, depthTextures[1 - currentDepthTexture])
        GL.glUniform1f(stereoDepthBlend, if (hasPreviousDepth) depthBlend else 1f)
        GL.glViewport(0, 0, leftWidth, destination.height)
        GL.glUniform1f(stereoDisplacement, separation)
        draw()
        GL.glViewport(leftWidth, 0, rightWidth, destination.height)
        GL.glUniform1f(stereoDisplacement, -separation)
        draw()
        checkGl()
    }

    /** Small debug-only framebuffer probes, taken before the SBS back buffer is swapped. */
    fun sampleEyeDifference(destination: Anime4kSize): Pair<Int, Int> {
        if (destination.width % 2 != 0) return 0 to 0
        val width = destination.width / 2
        val height = destination.height
        val patchWidth = minOf(96, width)
        val patchHeight = minOf(8, height)
        val bytes = patchWidth * patchHeight * 4
        val left = ByteBuffer.allocateDirect(bytes)
        val right = ByteBuffer.allocateDirect(bytes)
        val points = listOf(0.30f to 0.46f, 0.50f to 0.56f, 0.70f to 0.46f)
        var different = 0
        for ((horizontal, vertical) in points) {
            val leftX = (width * horizontal).toInt().coerceIn(0, width - patchWidth)
            val rightWidth = destination.width - width
            val rightX = width + (rightWidth * horizontal).toInt().coerceIn(0, rightWidth - patchWidth)
            val y = (height * vertical).toInt().coerceIn(0, height - patchHeight)
            left.clear()
            right.clear()
            GL.glReadPixels(leftX, y, patchWidth, patchHeight, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, left)
            GL.glReadPixels(rightX, y, patchWidth, patchHeight, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, right)
            for (offset in 0 until bytes step 4) {
                if ((0..2).any { channel ->
                    val index = offset + channel
                    kotlin.math.abs((left.get(index).toInt() and 255) - (right.get(index).toInt() and 255)) > 2
                }) different++
            }
        }
        checkGl()
        return different to (patchWidth * patchHeight * points.size)
    }

    fun release() {
        if (pixelFence != 0L) GL.glDeleteSync(pixelFence)
        GL.glDeleteBuffers(1, intArrayOf(pixelBuffer), 0)
        GL.glDeleteFramebuffers(1, intArrayOf(smallFramebuffer), 0)
        GL.glDeleteTextures(4, intArrayOf(externalTexture, smallTexture, depthTextures[0], depthTextures[1]), 0)
        GL.glDeleteVertexArrays(1, intArrayOf(vertexArray), 0)
        GL.glDeleteProgram(resizeProgram)
        GL.glDeleteProgram(stereoProgram)
    }

    private companion object {
        // FBO readback starts at its bottom, so the inference resize pass writes the
        // top of the picture there. Rows then already have the model's order.
        const val RESIZE_FRAGMENT = """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision highp float;
            uniform highp samplerExternalOES sourceTexture;
            uniform mat4 sourceTransform;
            in vec2 imagePosition;
            out vec4 fragmentColor;
            void main() {
                vec2 decoderUv = (sourceTransform * vec4(imagePosition, 0.0, 1.0)).xy;
                fragmentColor = vec4(texture(sourceTexture, decoderUv).rgb, 1.0);
            }
        """

        // At small disparities, confidence-weighted inverse reprojection keeps
        // edges from switching abruptly between competing depth intersections.
        const val STEREO_FRAGMENT = """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision highp float;
            uniform highp samplerExternalOES sourceTexture;
            uniform highp sampler2D depthTexture;
            uniform highp sampler2D previousDepthTexture;
            uniform mat4 sourceTransform;
            uniform float displacement;
            uniform float depthBlend;
            in vec2 imagePosition;
            out vec4 fragmentColor;
            float depthAt(float x) {
                vec2 location = vec2(x, imagePosition.y);
                float next = texture(depthTexture, location).r;
                if (depthBlend >= 0.999) return next;
                return mix(texture(previousDepthTexture, location).r, next, depthBlend);
            }
            void main() {
                float x = imagePosition.x;
                float d = displacement * smoothstep(0.0, 0.035, min(x, 1.0 - x));
                if (abs(d) > 0.000001) {
                    float initial = depthAt(x);
                    float refined = depthAt(x - d * (initial - 0.5));
                    float confidence = 1.0 - smoothstep(0.025, 0.18, abs(refined - initial));
                    float depth = mix(initial, refined, confidence);
                    float scale = mix(0.42, 1.0, confidence);
                    x = clamp(x - d * (depth - 0.5) * scale, 0.0, 1.0);
                }
                vec2 uv = vec2(x, 1.0 - imagePosition.y);
                vec2 decoderUv = (sourceTransform * vec4(uv, 0.0, 1.0)).xy;
                fragmentColor = vec4(texture(sourceTexture, decoderUv).rgb, 1.0);
            }
        """

        fun uniform(program: Int, name: String): Int = GL.glGetUniformLocation(program, name).also { check(it >= 0) }

        fun setSampler(program: Int, name: String, index: Int) {
            GL.glUseProgram(program)
            GL.glUniform1i(uniform(program, name), index)
        }

        fun generate(callback: (Int, IntArray, Int) -> Unit): Int {
            val handle = IntArray(1)
            callback(1, handle, 0)
            return handle.single().also { check(it != 0) }
        }

        fun compile(kind: Int, source: String): Int {
            val id = GL.glCreateShader(kind)
            check(id != 0)
            GL.glShaderSource(id, source)
            GL.glCompileShader(id)
            val status = IntArray(1)
            GL.glGetShaderiv(id, GL.GL_COMPILE_STATUS, status, 0)
            if (status[0] != GL.GL_TRUE) {
                val details = GL.glGetShaderInfoLog(id)
                GL.glDeleteShader(id)
                error("Stereo GLES compile error: $details")
            }
            return id
        }

        fun link(vertex: Int, source: String): Int {
            val fragment = compile(GL.GL_FRAGMENT_SHADER, source)
            try {
                val id = GL.glCreateProgram()
                check(id != 0)
                GL.glAttachShader(id, vertex)
                GL.glAttachShader(id, fragment)
                GL.glLinkProgram(id)
                val status = IntArray(1)
                GL.glGetProgramiv(id, GL.GL_LINK_STATUS, status, 0)
                if (status[0] != GL.GL_TRUE) {
                    val details = GL.glGetProgramInfoLog(id)
                    GL.glDeleteProgram(id)
                    error("Stereo GLES link error: $details")
                }
                GL.glDetachShader(id, vertex)
                GL.glDetachShader(id, fragment)
                return id
            } finally {
                GL.glDeleteShader(fragment)
            }
        }

        fun bind(unit: Int, target: Int, texture: Int) {
            GL.glActiveTexture(unit)
            GL.glBindTexture(target, texture)
        }

        fun textureParameters(target: Int) {
            GL.glTexParameteri(target, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR)
            GL.glTexParameteri(target, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR)
            GL.glTexParameteri(target, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE)
            GL.glTexParameteri(target, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE)
        }

        fun draw() = GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3)

        fun checkGl() {
            val error = GL.glGetError()
            check(error == GL.GL_NO_ERROR) { "Stereo GLES error: 0x${error.toString(16)}" }
        }
    }
}
