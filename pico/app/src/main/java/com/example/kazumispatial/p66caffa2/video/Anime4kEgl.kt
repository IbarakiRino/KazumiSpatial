package com.example.kazumispatial.p66caffa2.video

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLSurface
import android.opengl.EGLExt
import android.view.Surface

/** All EGL calls for this context are made on its single render thread. */
internal class Anime4kEgl {
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var offscreen = EGL14.EGL_NO_SURFACE
    private var output = EGL14.EGL_NO_SURFACE
    private var current = EGL14.EGL_NO_SURFACE
    private var initialized = false
    private val dimensions = IntArray(2)

    fun initialize() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY)
        val version = IntArray(2)
        initialized = EGL14.eglInitialize(display, version, 0, version, 1)
        check(initialized)
        check(EGL14.eglBindAPI(EGL14.EGL_OPENGL_ES_API))

        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val configAttributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, configAttributes, 0, configs, 0, configs.size, count, 0))
        check(count[0] > 0)
        val selected = checkNotNull(configs[0])
        config = selected

        val contextAttributes = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, selected, EGL14.EGL_NO_CONTEXT, contextAttributes, 0)
        check(context != EGL14.EGL_NO_CONTEXT)
        val offscreenAttributes = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        offscreen = EGL14.eglCreatePbufferSurface(display, selected, offscreenAttributes, 0)
        useOffscreen()
    }

    fun setOutput(surface: Surface?) {
        disconnectOutput()
        if (surface == null) return
        check(surface.isValid)
        output = EGL14.eglCreateWindowSurface(display, checkNotNull(config), surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(output != EGL14.EGL_NO_SURFACE)
    }

    fun useOutput(): Anime4kSize {
        check(makeCurrent(output))
        return outputSize()
    }

    fun outputSize(): Anime4kSize {
        check(output != EGL14.EGL_NO_SURFACE)
        check(EGL14.eglQuerySurface(display, output, EGL14.EGL_WIDTH, dimensions, 0))
        check(EGL14.eglQuerySurface(display, output, EGL14.EGL_HEIGHT, dimensions, 1))
        check(dimensions[0] > 0 && dimensions[1] > 0)
        return Anime4kSize(dimensions[0], dimensions[1])
    }

    fun swapOutput() {
        check(EGL14.eglSwapBuffers(display, output))
    }

    fun tryUseOffscreen(): Boolean = makeCurrent(offscreen)

    fun useOffscreen() {
        check(tryUseOffscreen())
    }

    fun disconnectOutput() {
        if (output == EGL14.EGL_NO_SURFACE) return
        if (!tryUseOffscreen()) unbindContext()
        EGL14.eglDestroySurface(display, output)
        output = EGL14.EGL_NO_SURFACE
    }

    fun release() {
        if (!initialized) return
        disconnectOutput()
        unbindContext()
        if (offscreen != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, offscreen)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
        EGL14.eglReleaseThread()
        initialized = false
    }

    private fun makeCurrent(surface: EGLSurface): Boolean {
        if (surface == EGL14.EGL_NO_SURFACE) return false
        if (surface == current) return true
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return false
        current = surface
        return true
    }

    private fun unbindContext() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        current = EGL14.EGL_NO_SURFACE
    }
}
