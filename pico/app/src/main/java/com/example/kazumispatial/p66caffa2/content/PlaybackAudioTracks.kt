package com.example.kazumispatial.p66caffa2.content

import androidx.media3.common.C
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

internal data class AudioTrackChoice(val group: TrackGroup, val index: Int)

internal data class AudioTrackOption(
    val choice: AudioTrackChoice,
    val label: String?,
    val language: String?,
    val channels: Int?,
    val selectedInPlayer: Boolean,
)

@androidx.annotation.OptIn(UnstableApi::class)
internal fun Tracks.embeddedAudioTracks(): List<AudioTrackOption> = buildList {
    for (group in groups) {
        if (group.type != C.TRACK_TYPE_AUDIO) continue
        for (index in 0 until group.length) {
            if (!group.isTrackSupported(index)) continue
            val format = group.getTrackFormat(index)
            add(AudioTrackOption(
                choice = AudioTrackChoice(group.mediaTrackGroup, index),
                label = format.label?.trim()?.take(100)?.takeIf(String::isNotEmpty),
                language = format.language?.takeUnless { it == C.LANGUAGE_UNDETERMINED },
                channels = format.channelCount.takeIf { it > 0 },
                selectedInPlayer = group.isTrackSelected(index),
            ))
        }
    }
}
