package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.ToggleButton
import com.pico.spatial.ui.design.menu.MenuItem

internal const val DEFAULT_VIDEO_ASPECT = 16f / 9f
internal const val CINEMA_SCREEN_DISTANCE_METERS = 2f
internal const val CINEMA_MIN_DISTANCE_METERS = 1.4f
internal const val CINEMA_MAX_DISTANCE_METERS = 2.8f
internal const val CINEMA_MIN_WIDTH_METERS = 1.05f
internal const val CINEMA_MAX_WIDTH_METERS = 2.1f
private const val CINEMA_DEFAULT_WIDTH_METERS = 1.5f
private const val SHARED_MIN_SCALE_PERCENT = 60
private const val SHARED_FIT_SCALE_PERCENT = 100
private const val SHARED_SCALE_STEP_PERCENT = 5

internal fun videoDisplayAspect(width: Int, height: Int, pixelAspect: Float): Float {
    if (width <= 0 || height <= 0) return DEFAULT_VIDEO_ASPECT
    val pixels = pixelAspect.takeIf { it.isFinite() && it > 0f } ?: 1f
    val displayAspect = (width.toDouble() * pixels / height).toFloat()
    return displayAspect.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_VIDEO_ASPECT
}

internal data class VideoScreenSize(val width: Float, val height: Float)

internal fun fitVideoScreen(maxWidth: Float, maxHeight: Float, aspect: Float): VideoScreenSize? {
    if (!maxWidth.isFinite() || !maxHeight.isFinite() || maxWidth <= 0f || maxHeight <= 0f) return null
    val ratio = aspect.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_VIDEO_ASPECT
    val fitted = if (ratio >= maxWidth / maxHeight) {
        VideoScreenSize(maxWidth, maxWidth / ratio)
    } else {
        VideoScreenSize(maxHeight * ratio, maxHeight)
    }
    // An extreme ratio outside float geometry's representable range does not have a renderable plane.
    return fitted.takeIf { it.width > 0f && it.height > 0f }
}

internal enum class VideoPlacement(
    val cinemaOffsetMeters: Float,
    @StringRes val label: Int,
) {
    Left(-0.30f, R.string.screen_placement_left),
    Center(0f, R.string.screen_placement_center),
    Right(0.30f, R.string.screen_placement_right),
}

internal data class VideoScreenLayout(
    val sharedScalePercent: Int = SHARED_FIT_SCALE_PERCENT,
    val placement: VideoPlacement = VideoPlacement.Center,
    val cinemaDistanceMeters: Float = CINEMA_SCREEN_DISTANCE_METERS,
    val cinemaWidthMeters: Float = CINEMA_DEFAULT_WIDTH_METERS,
) {
    fun adjustSharedScale(increment: Int): VideoScreenLayout =
        copy(sharedScalePercent = (sharedScalePercent + increment).coerceIn(SHARED_MIN_SCALE_PERCENT, SHARED_FIT_SCALE_PERCENT))

    fun adjustCinemaWidth(increment: Float): VideoScreenLayout =
        copy(cinemaWidthMeters = steppedValue(cinemaWidthMeters, increment, CINEMA_MIN_WIDTH_METERS, CINEMA_MAX_WIDTH_METERS))

    fun adjustCinemaDistance(increment: Float): VideoScreenLayout =
        copy(cinemaDistanceMeters = steppedValue(cinemaDistanceMeters, increment, CINEMA_MIN_DISTANCE_METERS, CINEMA_MAX_DISTANCE_METERS))

    fun fitShared(availableWidth: Float, availableHeight: Float, aspect: Float): VideoScreenSize? {
        val scale = sharedScalePercent / 100f
        return fitVideoScreen(availableWidth, availableHeight, aspect)?.let { fitted ->
            VideoScreenSize(fitted.width * scale, fitted.height * scale)
                .takeIf { it.width > 0f && it.height > 0f }
        }
    }

    fun fitCinema(aspect: Float): VideoScreenSize {
        val width = cinemaWidthMeters
        val height = width / DEFAULT_VIDEO_ASPECT
        return fitVideoScreen(width, height, aspect) ?: VideoScreenSize(width, height)
    }
}

private fun steppedValue(current: Float, increment: Float, min: Float, max: Float): Float =
    (kotlin.math.round((current + increment) * 100f) / 100f).coerceIn(min, max)

internal class VideoScreenLayoutState(private val preferences: SharedPreferences, val space: VideoSpace) {
    var layout by mutableStateOf(loadVideoScreenLayout(preferences, space))
        private set

    fun change(layout: VideoScreenLayout) {
        if (this.layout == layout) return
        this.layout = layout
        preferences.edit {
            remove("size")
            putString("placement", layout.placement.name)
            if (space == VideoSpace.Cinema) {
                putFloat("distance", layout.cinemaDistanceMeters)
                putFloat("cinema_width", layout.cinemaWidthMeters)
            } else {
                putInt("shared_scale_percent", layout.sharedScalePercent)
            }
        }
    }
}

private fun loadVideoScreenLayout(preferences: SharedPreferences, space: VideoSpace): VideoScreenLayout {
    val legacySize = preferences.getString("size", null)
    val savedPlacement = preferences.getString("placement", null)
    val placement = VideoPlacement.entries.firstOrNull { it.name == savedPlacement } ?: VideoPlacement.Center
    return if (space == VideoSpace.Shared) {
        val legacyScale = if (legacySize == "Compact") 70 else SHARED_FIT_SCALE_PERCENT
        VideoScreenLayout(
            placement = placement,
            sharedScalePercent = preferences.getInt("shared_scale_percent", legacyScale)
                .coerceIn(SHARED_MIN_SCALE_PERCENT, SHARED_FIT_SCALE_PERCENT),
        )
    } else {
        val legacyWidth = when (legacySize) {
            "Compact" -> 1.15f
            "Large" -> 2.1f
            else -> CINEMA_DEFAULT_WIDTH_METERS
        }
        VideoScreenLayout(
            placement = placement,
            cinemaDistanceMeters = preferences.getFloat("distance", CINEMA_SCREEN_DISTANCE_METERS)
                .takeIf(Float::isFinite)?.coerceIn(CINEMA_MIN_DISTANCE_METERS, CINEMA_MAX_DISTANCE_METERS)
                ?: CINEMA_SCREEN_DISTANCE_METERS,
            cinemaWidthMeters = preferences.getFloat("cinema_width", legacyWidth)
                .takeIf(Float::isFinite)?.coerceIn(CINEMA_MIN_WIDTH_METERS, CINEMA_MAX_WIDTH_METERS)
                ?: legacyWidth,
        )
    }
}

@Composable
internal fun rememberVideoScreenLayout(space: VideoSpace): VideoScreenLayoutState {
    val context = LocalContext.current.applicationContext
    return remember(context, space) {
        val name = if (space == VideoSpace.Shared) "shared_screen_layout" else "cinema_screen_layout"
        VideoScreenLayoutState(context.getSharedPreferences(name, Context.MODE_PRIVATE), space)
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun VideoScreenLayoutOptions(state: VideoScreenLayoutState) {
    val layout = state.layout
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.space == VideoSpace.Cinema) {
            ScreenAdjustment(
                label = stringResource(R.string.screen_width_meters, layout.cinemaWidthMeters),
                decrease = R.string.screen_smaller,
                increase = R.string.screen_larger,
                canDecrease = layout.cinemaWidthMeters > CINEMA_MIN_WIDTH_METERS,
                canIncrease = layout.cinemaWidthMeters < CINEMA_MAX_WIDTH_METERS,
                onDecrease = { state.change(layout.adjustCinemaWidth(-0.10f)) },
                onIncrease = { state.change(layout.adjustCinemaWidth(0.10f)) },
            )
            ScreenAdjustment(
                label = stringResource(R.string.screen_distance_meters, layout.cinemaDistanceMeters),
                decrease = R.string.screen_nearer,
                increase = R.string.screen_farther,
                canDecrease = layout.cinemaDistanceMeters > CINEMA_MIN_DISTANCE_METERS,
                canIncrease = layout.cinemaDistanceMeters < CINEMA_MAX_DISTANCE_METERS,
                onDecrease = { state.change(layout.adjustCinemaDistance(-0.20f)) },
                onIncrease = { state.change(layout.adjustCinemaDistance(0.20f)) },
            )
        } else {
            ScreenAdjustment(
                label = stringResource(R.string.screen_shared_scale_percent, layout.sharedScalePercent),
                decrease = R.string.screen_smaller,
                increase = R.string.screen_larger,
                canDecrease = layout.sharedScalePercent > SHARED_MIN_SCALE_PERCENT,
                canIncrease = layout.sharedScalePercent < SHARED_FIT_SCALE_PERCENT,
                onDecrease = { state.change(layout.adjustSharedScale(-SHARED_SCALE_STEP_PERCENT)) },
                onIncrease = { state.change(layout.adjustSharedScale(SHARED_SCALE_STEP_PERCENT)) },
            )
            Button(
                enabled = layout.sharedScalePercent != SHARED_FIT_SCALE_PERCENT,
                size = ButtonDefaults.Small,
                onClick = { state.change(layout.copy(sharedScalePercent = SHARED_FIT_SCALE_PERCENT)) },
            ) { Text(stringResource(R.string.screen_fit_window)) }
        }
        Text(stringResource(R.string.screen_placement))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VideoPlacement.entries.forEach { placement ->
                ToggleButton(
                    checked = layout.placement == placement,
                    onCheckedChange = { state.change(layout.copy(placement = placement)) },
                    size = ButtonDefaults.Small,
                ) { Text(stringResource(placement.label)) }
            }
        }
        if (state.space == VideoSpace.Cinema || layout.placement != VideoPlacement.Center) {
            MenuItem(
                title = { Text(stringResource(R.string.screen_reset_layout)) },
                onClick = { state.change(VideoScreenLayout()) },
            )
        }
    }
}

@Composable
private fun ScreenAdjustment(
    label: String,
    @StringRes decrease: Int,
    @StringRes increase: Int,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val decreaseLabel = stringResource(decrease)
        val increaseLabel = stringResource(increase)
        Button(
            onClick = onDecrease,
            enabled = canDecrease,
            size = ButtonDefaults.Small,
            modifier = Modifier.semantics { contentDescription = decreaseLabel },
        ) { Text("−", modifier = Modifier.clearAndSetSemantics {}) }
        Text(label, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
        Button(
            onClick = onIncrease,
            enabled = canIncrease,
            size = ButtonDefaults.Small,
            modifier = Modifier.semantics { contentDescription = increaseLabel },
        ) { Text("+", modifier = Modifier.clearAndSetSemantics {}) }
    }
}
