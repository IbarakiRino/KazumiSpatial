package com.example.kazumispatial.p66caffa2.content

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SubtitleSelectionTest {
    @Test
    fun newMediaClearsOnlySpecificTrackOverride() {
        val specific = SubtitleSelection.Track(group("captions"), 0)

        assertEquals(SubtitleSelection.Auto, specific.forNewMedia())
        assertEquals(SubtitleSelection.Auto, SubtitleSelection.Auto.forNewMedia())
        assertEquals(SubtitleSelection.Off, SubtitleSelection.Off.forNewMedia())
    }

    @Test
    fun exactGroupIdentityRetainsSelectionAcrossTrackRefresh() {
        val specific = SubtitleSelection.Track(group("captions"), 0)
        val restored = SubtitleSelection.Track(group("captions"), 0)
        val sameLanguageButDifferentGroup = SubtitleSelection.Track(group("commentary"), 0)

        assertEquals(specific, specific.forAvailableTracks(null))
        assertEquals(specific, specific.forAvailableTracks(listOf(option(restored))))
        assertEquals(
            SubtitleSelection.Auto,
            specific.forAvailableTracks(listOf(option(sameLanguageButDifferentGroup))),
        )
        assertEquals(SubtitleSelection.Auto, specific.forAvailableTracks(emptyList()))
        assertEquals(
            SubtitleSelection.Auto,
            specific.forAvailableTracks(listOf(option(restored).copy(issue = SubtitleTrackIssue.Format))),
        )
    }

    @Test
    fun listRetainsUnavailableTracksWithTheirActualCompatibility() {
        val text = group("text")
        val bitmap = group("bitmap", MimeTypes.APPLICATION_PGS)
        val transcodedBitmap = group("transcoded bitmap", MimeTypes.APPLICATION_MEDIA3_CUES, MimeTypes.APPLICATION_DVBSUBS)
        val unsupported = group("unsupported", MimeTypes.APPLICATION_SUBRIP)
        val video = group("video", MimeTypes.VIDEO_H264)
        val tracks = Tracks(
            listOf(
                reportedTrack(text, C.FORMAT_HANDLED, true),
                reportedTrack(bitmap, C.FORMAT_UNSUPPORTED_SUBTYPE, false),
                reportedTrack(transcodedBitmap, C.FORMAT_HANDLED, false),
                reportedTrack(unsupported, C.FORMAT_HANDLED, false),
                reportedTrack(video, C.FORMAT_HANDLED, true),
            ),
        )

        val options = tracks.embeddedSubtitleTracks()
        assertEquals(listOf(null, SubtitleTrackIssue.Bitmap, SubtitleTrackIssue.Bitmap, SubtitleTrackIssue.Format), options.map { it.issue })
        val choice = options.first()
        assertEquals(SubtitleSelection.Track(text, 0), choice.selection)
        assertEquals("en", choice.language)
        assertTrue(choice.selectedInPlayer)
    }

    @Test
    fun autoUsesMedia3sTextChoiceWithinTheSupportedTracks() {
        // DefaultMediaSourceFactory enables extraction-time subtitle transcoding on the HLS delegate.
        val hlsText = DefaultHlsExtractorFactory()
            .experimentalParseSubtitlesDuringExtraction(true)
            .getOutputTextFormat(format(MimeTypes.TEXT_VTT, null, C.SELECTION_FLAG_DEFAULT))
        val bitmap = format(MimeTypes.APPLICATION_MEDIA3_CUES, MimeTypes.APPLICATION_PGS, C.SELECTION_FLAG_DEFAULT)
        val captions = TrackGroup("captions", bitmap, hlsText)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            verifyTrackSelection(captions, bitmap, hlsText)
        }
    }

    private fun verifyTrackSelection(captions: TrackGroup, bitmap: Format, hlsText: Format) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val renderer = TextRenderer({}, Looper.getMainLooper())
        val selector = SubtitleTrackSelector(context)
        selector.init({}, DefaultBandwidthMeter.getSingletonInstance(context))
        fun options(group: TrackGroup): List<SubtitleTrackOption> = selector.selectTracks(
            arrayOf(renderer.capabilities),
            TrackGroupArray(group),
            MediaSource.MediaPeriodId(Any()),
            Timeline.EMPTY,
        ).tracks.embeddedSubtitleTracks()

        try {
            assertEquals(MimeTypes.APPLICATION_MEDIA3_CUES, hlsText.sampleMimeType)
            val automatic = options(captions)
            assertEquals(SubtitleTrackIssue.Bitmap, automatic[0].issue)
            assertFalse(automatic[0].selectedInPlayer)
            assertNull(automatic[1].issue)
            assertTrue(automatic[1].selectedInPlayer)

            selector.parameters = selector.parameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(captions, 1))
                .build()
            assertTrue(options(captions)[1].selectedInPlayer)

            selector.parameters = selector.parameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            assertTrue(options(captions).none(SubtitleTrackOption::selectedInPlayer))

            selector.parameters = selector.parameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
            val bitmapOnly = options(TrackGroup("bitmap only", bitmap)).single()
            assertEquals(SubtitleTrackIssue.Bitmap, bitmapOnly.issue)
            assertFalse(bitmapOnly.selectedInPlayer)
        } finally {
            selector.release()
        }
    }

    private fun group(id: String, mimeType: String = MimeTypes.APPLICATION_MEDIA3_CUES, codecs: String? = null): TrackGroup =
        TrackGroup(id, format(mimeType, codecs))

    private fun format(mimeType: String, codecs: String?, flags: Int = 0): Format = Format.Builder()
        .setSampleMimeType(mimeType)
        .setCodecs(codecs)
        .setLanguage("en")
        .setSelectionFlags(flags)
        .build()

    private fun option(selection: SubtitleSelection.Track) =
        SubtitleTrackOption(selection, null, "en", false, null)

    private fun reportedTrack(group: TrackGroup, support: Int, selected: Boolean) =
        Tracks.Group(group, false, intArrayOf(support), booleanArrayOf(selected))
}
