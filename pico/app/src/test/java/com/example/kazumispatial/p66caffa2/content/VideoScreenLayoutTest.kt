package com.example.kazumispatial.p66caffa2.content

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoScreenLayoutTest {
    @Test
    fun sourceDisplayAspectIncludesNonSquarePixelsAndUsesSensibleDefaults() {
        assertEquals(4f / 3f, videoDisplayAspect(720, 480, 8f / 9f), 0.0001f)
        assertEquals(9f / 16f, videoDisplayAspect(1080, 1920, 1f), 0.0001f)
        assertEquals(DEFAULT_VIDEO_ASPECT, videoDisplayAspect(0, 0, 1f), 0.0001f)
        assertEquals(4f / 3f, videoDisplayAspect(640, 480, Float.NaN), 0.0001f)
    }

    @Test
    fun sharedFittingRespectsWindowResizeWithoutStretchingPortraitOrUltrawideVideo() {
        val fitted = VideoScreenLayout()
        val portrait = checkNotNull(fitted.fitShared(920f, 680f, 9f / 16f))
        assertEquals(680f, portrait.height, 0.001f)
        assertEquals(9f / 16f, portrait.width / portrait.height, 0.0001f)
        val ultrawide = checkNotNull(fitted.fitShared(1000f, 500f, 2.39f))
        assertEquals(1000f, ultrawide.width, 0.001f)
        assertEquals(2.39f, ultrawide.width / ultrawide.height, 0.0001f)
        assertNull(fitted.fitShared(0f, 310f, DEFAULT_VIDEO_ASPECT))
    }

    @Test
    fun sharedScaleChangesBothDimensionsAndStaysWithinBounds() {
        val default = VideoScreenLayout(placement = VideoPlacement.Right)
        val fitted = checkNotNull(default.fitShared(960f, 600f, DEFAULT_VIDEO_ASPECT))
        val smaller = default.adjustSharedScale(-5)
        val scaled = checkNotNull(smaller.fitShared(960f, 600f, DEFAULT_VIDEO_ASPECT))
        assertEquals(95, smaller.sharedScalePercent)
        assertEquals(0.95f * fitted.width, scaled.width, 0.001f)
        assertEquals(0.95f * fitted.height, scaled.height, 0.001f)
        assertEquals(VideoPlacement.Right, smaller.placement)
        assertEquals(60, smaller.adjustSharedScale(-100).sharedScalePercent)
        assertEquals(default, smaller.adjustSharedScale(100))
    }

    @Test
    fun cinemaWidthChangesSizeWithinAspectAndDefaultCentersScreen() {
        val default = VideoScreenLayout()
        val compact = default.adjustCinemaWidth(-0.1f).fitCinema(1f)
        val large = default.adjustCinemaWidth(0.1f).fitCinema(1f)
        assertEquals(1f, large.width / large.height, 0.0001f)
        assertTrue(large.width > compact.width)
        assertTrue(VideoPlacement.Left.cinemaOffsetMeters < default.placement.cinemaOffsetMeters)
        assertTrue(VideoPlacement.Right.cinemaOffsetMeters > default.placement.cinemaOffsetMeters)
        assertEquals(1.5f, default.fitCinema(DEFAULT_VIDEO_ASPECT).width, 0.0001f)
        assertEquals(0f, default.placement.cinemaOffsetMeters, 0.0001f)
    }

    @Test
    fun sharedCompactPreferenceMigratesAndNewScalePersists() {
        val prefs = screenPreferences("size" to "Compact", "placement" to "Left")
        val state = VideoScreenLayoutState(prefs, VideoSpace.Shared)
        assertEquals(70, state.layout.sharedScalePercent)
        assertEquals(VideoPlacement.Left, state.layout.placement)

        state.change(state.layout.adjustSharedScale(-5))
        assertEquals(state.layout, VideoScreenLayoutState(prefs, VideoSpace.Shared).layout)
        assertEquals(100, VideoScreenLayoutState(screenPreferences("size" to "Large"), VideoSpace.Shared).layout.sharedScalePercent)
    }

    @Test
    fun cinemaKeepsLegacyPresetWidthsAndExplicitOverrides() {
        val compact = screenPreferences("size" to "Compact")
        assertEquals(1.15f, VideoScreenLayoutState(compact, VideoSpace.Cinema).layout.cinemaWidthMeters, 0.0001f)

        val prefs = screenPreferences("size" to "Large", "cinema_width" to 1.7f, "distance" to 2.4f)
        val state = VideoScreenLayoutState(prefs, VideoSpace.Cinema)
        assertEquals(1.7f, state.layout.cinemaWidthMeters, 0.0001f)
        assertEquals(2.4f, state.layout.cinemaDistanceMeters, 0.0001f)

        state.change(state.layout.adjustCinemaWidth(0.1f))
        assertEquals(state.layout, VideoScreenLayoutState(prefs, VideoSpace.Cinema).layout)
        state.change(VideoScreenLayout())
        assertEquals(VideoScreenLayout(), VideoScreenLayoutState(prefs, VideoSpace.Cinema).layout)
    }

    private fun screenPreferences(vararg entries: Pair<String, Any>): SharedPreferences {
        val values = entries.toMap().toMutableMap()
        val editorType = SharedPreferences.Editor::class.java
        val editor = Proxy.newProxyInstance(editorType.classLoader, arrayOf(editorType)) { proxy, method, args ->
            when (method.name) {
                "putString", "putInt", "putFloat" -> proxy.also { values[args[0] as String] = args[1] }
                "remove" -> proxy.also { values.remove(args[0] as String) }
                "apply" -> null
                else -> error("Unexpected editor call: ${method.name}")
            }
        }
        val prefsType = SharedPreferences::class.java
        return Proxy.newProxyInstance(prefsType.classLoader, arrayOf(prefsType)) { _, method, args ->
            when (method.name) {
                "getString", "getInt", "getFloat" -> values[args[0] as String] ?: args[1]
                "edit" -> editor
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences
    }
}
