package com.example.kazumispatial.p66caffa2.content

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PlaybackAudioTracksTest {
    @Test
    fun preservesAudioGroupIndexLanguageAndActualSelection() {
        val audio = TrackGroup(
            "audio",
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage("en").setChannelCount(2).build(),
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage("ja").setChannelCount(6).build(),
        )
        val unsupportedAudio = Tracks.Group(
            audio, false,
            intArrayOf(C.FORMAT_UNSUPPORTED_SUBTYPE, C.FORMAT_HANDLED),
            booleanArrayOf(false, true),
        )
        val video = Tracks.Group(
            TrackGroup("video", Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build()),
            false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true),
        )
        val option = Tracks(listOf(video, unsupportedAudio)).embeddedAudioTracks().single()

        assertEquals(AudioTrackChoice(audio, 1), option.choice)
        assertEquals("ja", option.language)
        assertEquals(6, option.channels)
        assertTrue(option.selectedInPlayer)
    }
}
