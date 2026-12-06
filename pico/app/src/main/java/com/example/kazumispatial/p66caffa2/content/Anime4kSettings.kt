package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.example.kazumispatial.p66caffa2.video.Anime4kProfile
import com.example.kazumispatial.p66caffa2.video.anime4kProfile
import com.example.kazumispatial.p66caffa2.video.saveAnime4kProfile
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text

internal val anime4kChoices: List<Anime4kProfile?> = listOf(null, Anime4kProfile.Lightweight, Anime4kProfile.HighQuality)

@StringRes
internal fun anime4kChoiceLabel(profile: Anime4kProfile?): Int = when (profile) {
    null -> R.string.settings_anime4k_original
    Anime4kProfile.Lightweight -> R.string.settings_anime4k_lightweight
    Anime4kProfile.HighQuality -> R.string.settings_anime4k_high_quality
}

@Composable
internal fun Anime4kSettings(context: Context) {
    var selected by remember(context) { mutableStateOf(anime4kProfile(context)) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_anime4k), style = PicoTheme.typography.titleMedium)
        SegmentControl(modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
            for (profile in anime4kChoices) {
                SegmentItem(
                    title = { Text(stringResource(anime4kChoiceLabel(profile))) },
                    selected = profile == selected,
                    onClick = {
                        selected = profile
                        saveAnime4kProfile(context, profile)
                    },
                )
            }
        }
        Text(
            stringResource(R.string.settings_anime4k_detail),
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelSecondary,
        )
    }
}
