package com.example.kazumispatial.p66caffa2.content

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Slider
import com.pico.spatial.ui.design.Text
import kotlin.math.roundToInt

@Composable
internal fun DanmakuSettingsSection() {
    val store = rememberDanmakuPreferenceStore()
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.danmaku_settings_close else R.string.danmaku_settings_open))
        }
        if (expanded) {
            val settings = store.value
            DanmakuSettingSlider(R.string.danmaku_opacity, settings.opacityPercent, danmakuOpacityRange) { selected ->
                store.update { it.copy(opacityPercent = selected) }
            }
            DanmakuSettingSlider(R.string.danmaku_font_size, settings.fontSizePercent, danmakuFontSizeRange) { selected ->
                store.update { it.copy(fontSizePercent = selected) }
            }
            Text(stringResource(R.string.danmaku_density))
            SegmentControl {
                DanmakuDensity.entries.forEach { density ->
                    SegmentItem(
                        title = { Text(stringResource(densityLabel(density))) },
                        selected = settings.density == density,
                        onClick = { store.update { it.copy(density = density) } },
                    )
                }
            }
            DanmakuSettingSlider(R.string.danmaku_coverage, settings.coveragePercent, danmakuCoverageRange) { selected ->
                store.update { it.copy(coveragePercent = selected) }
            }
            Button(enabled = settings != DanmakuPreferences(), onClick = store::reset) {
                Text(stringResource(R.string.danmaku_settings_reset))
            }
        }
    }
}

@Composable
private fun DanmakuSettingSlider(
    @StringRes title: Int,
    value: Int,
    range: IntRange,
    onCommit: (Int) -> Unit,
) {
    var preview by remember(value) { mutableFloatStateOf(value.toFloat()) }
    val label = stringResource(title)
    Text(stringResource(R.string.danmaku_setting_percent, label, preview.roundToInt()))
    Slider(
        value = preview,
        valueRange = range.first.toFloat()..range.last.toFloat(),
        onValueChange = { preview = it },
        onValueChangeFinished = { onCommit(preview.roundToInt()) },
        modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().semantics { contentDescription = label },
    )
}

@StringRes
private fun densityLabel(density: DanmakuDensity): Int = when (density) {
    DanmakuDensity.Low -> R.string.danmaku_density_low
    DanmakuDensity.Medium -> R.string.danmaku_density_medium
    DanmakuDensity.High -> R.string.danmaku_density_high
}
