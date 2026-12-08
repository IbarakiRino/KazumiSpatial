package com.example.kazumispatial.p66caffa2.content

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.kazumispatial.p66caffa2.R
import com.example.kazumispatial.p66caffa2.video.Anime4kPlaybackState
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Slider
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.windows.popup.HorizontalPlacement
import com.pico.spatial.ui.design.windows.popup.VerticalPlacement
import java.util.Locale
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal val playbackSpeeds = listOf(0.5f, 1f, 1.25f, 1.5f, 2f)

internal fun playbackPosition(fraction: Float, durationMs: Long): Long? {
    if (!fraction.isFinite() || durationMs <= 0L) return null
    return (fraction.coerceIn(0f, 1f).toDouble() * durationMs).roundToLong().coerceIn(0L, durationMs)
}

internal fun playbackFraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs > 0L) (positionMs.coerceIn(0L, durationMs).toDouble() / durationMs).toFloat() else 0f

internal class SliderPreview {
    var value by mutableStateOf<Float?>(null)
        private set
    var revision: Long = 0L
        private set

    fun update(fraction: Float) {
        if (!fraction.isFinite()) return
        value = fraction.coerceIn(0f, 1f)
        revision++
    }

    fun cancel() {
        value = null
    }

    fun commit(expectedRevision: Long, setValue: (Float) -> Unit) {
        if (expectedRevision != revision) return
        val fraction = value ?: return
        cancel()
        setValue(fraction)
    }
}

@Composable
internal fun PlaybackTimeline(session: PlaybackSession, outputReady: Boolean) {
    val generation = session.mediaGeneration
    val enabled = outputReady && session.canScrub
    val preview = remember(session, generation, enabled) { SliderPreview() }
    val clock = session.clock
    val duration = clock.durationMs
    val position = preview.value?.let { playbackPosition(it, duration) } ?: clock.positionMs
    val currentTime = remember(position / 1_000L) { formatPlaybackTime(position) }
    val durationTime = if (duration > 0L) formatPlaybackTime(duration) else stringResource(R.string.player_time_unknown)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        key(preview) {
            CommitSlider(
                value = playbackFraction(clock.positionMs, duration),
                preview = preview,
                enabled = enabled,
                label = stringResource(R.string.player_seek_position),
                modifier = Modifier.weight(1f),
            ) { session.seekFromTimeline(generation, it) }
        }
        Text(stringResource(R.string.player_position_duration, currentTime, durationTime), maxLines = 1)
    }
}

@Composable
internal fun PlaybackSettingsMenu(
    session: PlaybackSession,
    screenLayout: VideoScreenLayoutState,
    outputReady: Boolean,
    screenMounted: Boolean = false,
    onChangeSource: (() -> Unit)? = null,
    onChangeDanmakuSource: (() -> Unit)? = null,
    screenOptions: @Composable () -> Unit = {},
    environmentOptions: @Composable (() -> Unit)? = null,
    playbackExtras: @Composable (() -> Unit)? = null,
    trigger: @Composable (() -> Unit, () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val picoPlayerUrl = session.picoPlayerUrl
    var expanded by remember(session.mediaGeneration) { mutableStateOf(false) }
    var picoPlayerFailed by remember(session.mediaGeneration) { mutableStateOf(false) }
    var panel by remember(session.mediaGeneration) { mutableStateOf(PlaybackOptions.Root) }
    fun show(next: PlaybackOptions) {
        val sameMenu = expanded && panel == next
        panel = next
        expanded = !sameMenu
    }
    val position = rememberMenuPositionProvider(
        horizontalPlacement = HorizontalPlacement.alignEnd(),
        verticalPlacement = VerticalPlacement.above(offset = 8.dp),
    )
    Box {
        trigger({ show(PlaybackOptions.Root) }, { show(PlaybackOptions.Screen) })
        if (expanded) {
            Menu(onDismissRequest = { expanded = false }, positionProvider = position) {
                Column(
                    modifier = Modifier.width(328.dp).heightIn(max = 360.dp)
                        .verticalScroll(key(panel) { rememberScrollState() })
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (panel != PlaybackOptions.Root) {
                        MenuItem(title = { Text(stringResource(R.string.watch_back)) }, onClick = {
                            panel = when (panel) {
                                PlaybackOptions.Audio, PlaybackOptions.Skip -> PlaybackOptions.Playback
                                else -> PlaybackOptions.Root
                            }
                        })
                    }
                    when (panel) {
                        PlaybackOptions.Root -> {
                            if (onChangeSource != null) MenuItem(
                                title = { Text(stringResource(R.string.player_change_source)) },
                                onClick = {
                                    expanded = false
                                    onChangeSource()
                                },
                            )
                            if (outputReady) MenuItem(
                                title = { Text(stringResource(R.string.player_playback_section)) },
                                onClick = { panel = PlaybackOptions.Playback },
                            )
                            if (outputReady && session.anime4kAvailable) {
                                MenuItem(
                                    title = { Text(stringResource(R.string.player_anime4k)) },
                                    subtitle = { Text(stringResource(anime4kChoiceLabel(session.currentAnime4kProfile))) },
                                    onClick = { panel = PlaybackOptions.SuperResolution },
                                )
                            }
                            if (session.hasSubtitleOptions) MenuItem(
                                title = { Text(stringResource(R.string.player_subtitles)) },
                                onClick = { panel = PlaybackOptions.Subtitles },
                            )
                            MenuItem(
                                title = { Text(stringResource(R.string.screen_layout)) },
                                onClick = { panel = PlaybackOptions.Screen },
                            )
                            if (environmentOptions != null) MenuItem(
                                title = { Text(stringResource(R.string.cinema_environment)) },
                                onClick = { panel = PlaybackOptions.Environment },
                            )
                            if (onChangeDanmakuSource != null) MenuItem(
                                title = { Text(stringResource(R.string.danmaku_change_match)) },
                                onClick = {
                                    expanded = false
                                    onChangeDanmakuSource()
                                },
                            )
                            if (picoPlayerUrl != null) MenuItem(
                                title = { Text(stringResource(R.string.pico_player_open)) },
                                onClick = {
                                    picoPlayerFailed = !session.handOffPlayback {
                                        context.openPicoPlayer(picoPlayerUrl.toUri())
                                    }
                                    if (!picoPlayerFailed) expanded = false
                                },
                            )
                            if (picoPlayerFailed) Text(stringResource(R.string.pico_player_unavailable))
                        }
                        PlaybackOptions.Playback -> {
                            if (session.audioTracks.isNotEmpty()) MenuItem(
                                title = { Text(stringResource(R.string.player_audio_tracks)) },
                                onClick = { panel = PlaybackOptions.Audio },
                            )
                            if (session.canSetSkipPoints) MenuItem(
                                title = { Text(stringResource(R.string.player_skip_points)) },
                                onClick = { panel = PlaybackOptions.Skip },
                            )
                            playbackExtras?.invoke()
                            VolumeAndSpeedOptions(session) { expanded = false }
                        }
                        PlaybackOptions.Subtitles -> SubtitleTrackOptions(session) { expanded = false }
                        PlaybackOptions.SuperResolution -> SuperResolutionOptions(session)
                        PlaybackOptions.Screen -> {
                            if (screenMounted) {
                                Text(stringResource(R.string.cinema_projection_mounted))
                            } else {
                                VideoScreenLayoutOptions(screenLayout)
                            }
                            screenOptions()
                        }
                        PlaybackOptions.Environment -> environmentOptions?.invoke()
                        PlaybackOptions.Audio -> AudioTrackOptions(session) { expanded = false }
                        PlaybackOptions.Skip -> SkipPointOptions(session) { expanded = false }
                    }
                }
            }
        }
    }
}

private enum class PlaybackOptions { Root, Playback, SuperResolution, Subtitles, Screen, Environment, Audio, Skip }

@Composable
private fun SuperResolutionOptions(session: PlaybackSession) {
    for (profile in anime4kChoices) {
        MenuItem(
            title = { Text(stringResource(anime4kChoiceLabel(profile))) },
            subtitle = if (profile == session.currentAnime4kProfile) ({ Text(stringResource(R.string.subtitle_selected)) }) else null,
            onClick = { session.changeAnime4kProfile(profile) },
        )
    }
    val status = when (session.anime4kState) {
        Anime4kPlaybackState.Off -> 0
        Anime4kPlaybackState.Preparing -> R.string.player_anime4k_preparing
        Anime4kPlaybackState.Active -> R.string.player_anime4k_active
        Anime4kPlaybackState.Limited -> R.string.player_anime4k_limited
        Anime4kPlaybackState.Restored -> R.string.player_anime4k_restored
        Anime4kPlaybackState.SmoothOriginal -> R.string.player_anime4k_smooth_original
        Anime4kPlaybackState.PausedForStereo -> R.string.player_anime4k_stereo
        Anime4kPlaybackState.Unsupported -> R.string.player_anime4k_unsupported
        Anime4kPlaybackState.Unnecessary -> R.string.player_anime4k_unnecessary
        Anime4kPlaybackState.Failed -> R.string.player_anime4k_failed
    }
    if (status != 0) {
        Text(
            stringResource(status),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            color = PicoTheme.colorScheme.labelSecondary,
            style = PicoTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun VolumeAndSpeedOptions(session: PlaybackSession, onSpeedSelected: () -> Unit) {
    val preview = remember(session) { SliderPreview() }
    Text(stringResource(R.string.player_volume_percent, ((preview.value ?: session.appVolume) * 100).roundToInt()))
    CommitSlider(
        value = session.appVolume,
        preview = preview,
        enabled = true,
        label = stringResource(R.string.player_app_volume),
        modifier = Modifier.fillMaxWidth(),
        onCommit = session::changeAppVolume,
    )
    Text(stringResource(R.string.player_playback_speed))
    playbackSpeeds.forEach { speed ->
        val label = if (speed == 1f) "1" else if (speed == 2f) "2" else speed.toString()
        MenuItem(
            title = { Text(stringResource(R.string.player_speed_option, label)) },
            subtitle = if (session.playbackSpeed == speed) ({ Text(stringResource(R.string.subtitle_selected)) }) else null,
            onClick = {
                session.changePlaybackSpeed(speed)
                onSpeedSelected()
            },
        )
    }
}

@Composable
private fun AudioTrackOptions(session: PlaybackSession, onSelected: () -> Unit) {
    MenuItem(
        title = { Text(stringResource(R.string.subtitle_auto)) },
        subtitle = if (session.audioTrackChoice == null) ({ Text(stringResource(R.string.subtitle_selected)) }) else null,
        onClick = {
            session.selectAudioTrack(null)
            onSelected()
        },
    )
    session.audioTracks.forEachIndexed { index, track ->
        val language = track.language?.let { Locale.forLanguageTag(it).displayLanguage }?.takeIf(String::isNotBlank)
        val name = track.label ?: language ?: stringResource(R.string.player_audio_track_number, index + 1)
        val details = listOfNotNull(
            track.channels?.let { pluralStringResource(R.plurals.player_audio_channels, it, it) },
            if (track.selectedInPlayer) stringResource(R.string.player_audio_active) else null,
        ).joinToString(" · ")
        MenuItem(
            title = { Text(name) },
            subtitle = if (details.isNotEmpty()) ({ Text(details) }) else null,
            onClick = {
                session.selectAudioTrack(track.choice)
                onSelected()
            },
        )
    }
}

@Composable
private fun SkipPointOptions(session: PlaybackSession, onSkip: () -> Unit) {
    var invalid by remember(session.mediaGeneration) { mutableStateOf(false) }
    val clock = session.clock
    val points = session.skipPoints.forDuration(clock.durationMs)
    if (!session.canSetSkipPoints) return
    if (points.target(SkipPoint.IntroEnd, clock.positionMs, clock.durationMs) != null) {
        MenuItem(title = { Text(stringResource(R.string.player_skip_intro)) }, onClick = {
            session.skip(SkipPoint.IntroEnd)
            onSkip()
        })
    }
    if (points.target(SkipPoint.CreditsStart, clock.positionMs, clock.durationMs) != null) {
        MenuItem(title = { Text(stringResource(R.string.player_skip_credits)) }, onClick = {
            session.skip(SkipPoint.CreditsStart)
            onSkip()
        })
    }
    val position = formatPlaybackTime(clock.positionMs)
    MenuItem(
        title = { Text(stringResource(R.string.player_mark_intro_end, position)) },
        subtitle = if (points.introEndMs > 0) ({
            Text(stringResource(R.string.player_skip_point_saved, formatPlaybackTime(points.introEndMs)))
        }) else null,
        onClick = { invalid = !session.markSkipPoint(SkipPoint.IntroEnd, clock.positionMs) },
    )
    MenuItem(
        title = { Text(stringResource(R.string.player_mark_credits_start, position)) },
        subtitle = if (points.creditsStartMs > 0) ({
            Text(stringResource(R.string.player_skip_point_saved, formatPlaybackTime(points.creditsStartMs)))
        }) else null,
        onClick = { invalid = !session.markSkipPoint(SkipPoint.CreditsStart, clock.positionMs) },
    )
    if (points.introEndMs != 0L || points.creditsStartMs != 0L) {
        MenuItem(title = { Text(stringResource(R.string.player_clear_skip_points)) }, onClick = {
            session.clearSkipPoints()
            invalid = false
        })
    }
    if (invalid) Text(stringResource(R.string.player_skip_point_invalid))
}

@Composable
private fun CommitSlider(
    value: Float,
    preview: SliderPreview,
    enabled: Boolean,
    label: String,
    modifier: Modifier,
    onCommit: (Float) -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    val latestCommit by rememberUpdatedState(onCommit)
    LaunchedEffect(interactions, preview) {
        var dragging = false
        interactions.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> dragging = true
                is DragInteraction.Stop -> dragging = false
                is DragInteraction.Cancel -> {
                    dragging = false
                    preview.cancel()
                }
                is PressInteraction.Cancel -> if (!dragging) preview.cancel()
            }
        }
    }
    Slider(
        value = preview.value ?: value,
        onValueChange = preview::update,
        onValueChangeFinished = {
            val revision = preview.revision
            val commit = latestCommit
            scope.launch {
                // PICO also reports completion on cancel. Observe the emitted interaction first.
                withFrameNanos { }
                preview.commit(revision, commit)
            }
        },
        modifier = modifier.semantics { contentDescription = label },
        enabled = enabled,
        interactionSource = interactions,
    )
}

internal fun formatPlaybackTime(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0L) / 1_000L
    val hours = seconds / 3_600L
    val minutes = seconds / 60L % 60L
    val secondLabel = (seconds % 60L).toString().padStart(2, '0')
    return if (hours == 0L) "$minutes:$secondLabel" else "$hours:${minutes.toString().padStart(2, '0')}:$secondLabel"
}
