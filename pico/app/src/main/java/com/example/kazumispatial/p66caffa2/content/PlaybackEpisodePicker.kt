package com.example.kazumispatial.p66caffa2.content

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.PlayerNext
import com.pico.spatial.ui.design.icons.outlined.PlayerPrevious
import com.pico.spatial.ui.design.icons.outlined.RectangleList
import com.pico.spatial.ui.design.menu.Menu

@Composable
internal fun PlaybackEpisodePicker(features: PlaybackFeatures, hitSize: Dp = 44.dp) {
    Box {
        PlayerIconButton(
            PicoIcons.Outlined.RectangleList,
            R.string.episode_picker_open,
            enabled = !features.changingEpisode,
            selected = features.episodePickerOpen,
            hitSize = hitSize,
            onClick = features::openEpisodePicker,
        )
        if (features.episodePickerOpen) {
            Menu(onDismissRequest = features::dismissEpisodePicker) {
                EpisodePickerContent(features)
            }
        }
    }
}

@Composable
private fun EpisodePickerContent(features: PlaybackFeatures) {
    val episodes = features.playableEpisodes
    val current = features.currentSelection?.episode
    val state = rememberLazyListState(initialFirstVisibleItemIndex = episodes.indexOf(current).coerceAtLeast(0))
    Column(
        modifier = Modifier.size(width = 360.dp, height = 320.dp)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.episode_picker_open), modifier = Modifier.weight(1f))
            Button(onClick = features::dismissEpisodePicker) {
                Text(stringResource(R.string.settings_cancel))
            }
        }
        if (features.hasEpisodeNavigation) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PlayerIconButton(
                    PicoIcons.Outlined.PlayerPrevious,
                    R.string.player_previous_episode,
                    enabled = features.canPreviousEpisode && !features.changingEpisode,
                    onClick = {
                        features.dismissEpisodePicker()
                        features.previousEpisode()
                    },
                )
                PlayerIconButton(
                    PicoIcons.Outlined.PlayerNext,
                    R.string.player_next_episode,
                    enabled = features.canNextEpisode && !features.changingEpisode,
                    onClick = {
                        features.dismissEpisodePicker()
                        features.nextEpisode()
                    },
                )
            }
        }
        if (features.changingEpisode) {
            CatalogLoading(stringResource(R.string.episode_picker_loading))
        } else if (features.episodeChangeMessage != 0) {
            Text(stringResource(features.episodeChangeMessage))
        }
        LazyColumn(
            state = state,
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(episodes) { episode ->
                val isCurrent = episode == current
                val roadNumber = episode.roadIndex + 1L
                val detail = if (episode.road.isBlank()) {
                    stringResource(R.string.episode_picker_unnamed_road, roadNumber, episode.number)
                } else {
                    stringResource(R.string.episode_picker_named_road, roadNumber, episode.road, episode.number)
                }
                ListItem(
                    modifier = Modifier.fillMaxWidth()
                        .semantics { selected = isCurrent }
                        .clickable(enabled = !isCurrent && !features.changingEpisode, role = Role.Button) {
                            features.chooseEpisode(episode)
                        },
                    headlineContent = { Text(episode.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingContent = if (isCurrent) ({ Text(stringResource(R.string.episode_picker_current)) }) else null,
                )
            }
        }
    }
}
