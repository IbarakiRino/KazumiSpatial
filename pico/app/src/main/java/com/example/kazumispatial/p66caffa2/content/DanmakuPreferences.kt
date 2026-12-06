package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import kotlin.math.floor

private const val PREFERENCES_NAME = "kazumi_danmaku_display"
private const val OPACITY = "opacity_percent"
private const val FONT_SIZE = "font_size_percent"
private const val DENSITY = "density"
private const val COVERAGE = "coverage_percent"
private const val EDGE_MARGIN = 0.035f

internal val danmakuOpacityRange = 10..100
internal val danmakuFontSizeRange = 75..150
internal val danmakuCoverageRange = 50..100

internal enum class DanmakuDensity(val scrollLanes: Int, val fixedLanes: Int) {
    Low(2, 1), Medium(5, 2), High(7, 2),
}

internal data class DanmakuPreferences(
    val opacityPercent: Int = 100,
    val fontSizePercent: Int = 100,
    val density: DanmakuDensity = DanmakuDensity.Medium,
    val coveragePercent: Int = 100,
) {
    fun normalized() = copy(
        opacityPercent = opacityPercent.coerceIn(danmakuOpacityRange),
        fontSizePercent = fontSizePercent.coerceIn(danmakuFontSizeRange),
        coveragePercent = coveragePercent.coerceIn(danmakuCoverageRange),
    )
}

internal data class DanmakuLayout(
    val fontSize: Float,
    val lineHeight: Float,
    val coverage: Float,
    val scrollLanes: Int,
    val fixedLanes: Int,
    private val lanePitch: Float,
) {
    fun laneTop(band: DanmakuBand, lane: Int): Float = when (band) {
        DanmakuBand.Top -> EDGE_MARGIN + lane * lanePitch
        DanmakuBand.Scroll -> EDGE_MARGIN + (fixedLanes + lane) * lanePitch
        DanmakuBand.Bottom -> coverage - EDGE_MARGIN - (fixedLanes - lane) * lanePitch
    }

    companion object {
        fun from(preferences: DanmakuPreferences): DanmakuLayout {
            val checked = preferences.normalized()
            val fontScale = checked.fontSizePercent / 100f
            val coverage = checked.coveragePercent / 100f
            val pitch = 0.082f * fontScale
            val lineHeight = 0.07f * fontScale
            // Reserve room for both fixed bands and keep the scrolling lanes between them.
            val slots = 1 + floor((coverage - 2 * EDGE_MARGIN - lineHeight) / pitch).toInt()
            val fixed = minOf(checked.density.fixedLanes, (slots - 1) / 2)
            val scroll = minOf(checked.density.scrollLanes, slots - 2 * fixed)
            return DanmakuLayout(0.052f * fontScale, lineHeight, coverage, scroll, fixed, pitch)
        }
    }
}

internal class DanmakuPreferenceStore(private val preferences: SharedPreferences) {
    var value by mutableStateOf(read())
        private set

    fun update(transform: (DanmakuPreferences) -> DanmakuPreferences) {
        val next = transform(read()).normalized()
        preferences.edit {
            putInt(OPACITY, next.opacityPercent)
            putInt(FONT_SIZE, next.fontSizePercent)
            putString(DENSITY, next.density.name)
            putInt(COVERAGE, next.coveragePercent)
        }
        value = next
    }

    fun reset() {
        preferences.edit {
            remove(OPACITY)
            remove(FONT_SIZE)
            remove(DENSITY)
            remove(COVERAGE)
        }
        value = DanmakuPreferences()
    }

    fun listen(): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> value = read() }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        value = read()
        return { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun read(): DanmakuPreferences {
        val saved = preferences.all
        val defaults = DanmakuPreferences()
        return DanmakuPreferences(
            opacityPercent = saved[OPACITY] as? Int ?: defaults.opacityPercent,
            fontSizePercent = saved[FONT_SIZE] as? Int ?: defaults.fontSizePercent,
            density = DanmakuDensity.entries.find { it.name == saved[DENSITY] } ?: defaults.density,
            coveragePercent = saved[COVERAGE] as? Int ?: defaults.coveragePercent,
        ).normalized()
    }
}

@Composable
internal fun rememberDanmakuPreferenceStore(): DanmakuPreferenceStore {
    val context = LocalContext.current.applicationContext
    val store = remember(context) {
        DanmakuPreferenceStore(context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE))
    }
    DisposableEffect(store) { onDispose(store.listen()) }
    return store
}
