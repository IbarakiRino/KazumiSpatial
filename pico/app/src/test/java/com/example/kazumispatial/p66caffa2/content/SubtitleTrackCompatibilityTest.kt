package com.example.kazumispatial.p66caffa2.content

import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class SubtitleTrackCompatibilityTest {
    @Test
    fun rawAndTranscodedBitmapFormatsAreExcludedEvenIfMedia3CanDecodeThem() {
        for (mime in listOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)) {
            assertEquals(SubtitleTrackIssue.Bitmap, subtitleTrackIssue(mime, null, supported = true))
            assertEquals(
                SubtitleTrackIssue.Bitmap,
                subtitleTrackIssue(MimeTypes.APPLICATION_MEDIA3_CUES, "$mime codec-info", supported = true),
            )
        }
    }

    @Test
    fun textCuesAndRawCeaRemainEligibleWhenTheRendererSupportsThem() {
        assertNull(subtitleTrackIssue(MimeTypes.APPLICATION_MEDIA3_CUES, MimeTypes.TEXT_VTT, supported = true))
        assertNull(subtitleTrackIssue(MimeTypes.APPLICATION_MEDIA3_CUES, MimeTypes.APPLICATION_SUBRIP, supported = true))
        assertNull(subtitleTrackIssue(MimeTypes.APPLICATION_CEA608, null, supported = true))
    }

    @Test
    fun untranscodedLegacyTextAndRendererRejectionsAreUnavailable() {
        assertEquals(SubtitleTrackIssue.Format, subtitleTrackIssue(MimeTypes.APPLICATION_SUBRIP, null, supported = true))
        assertEquals(SubtitleTrackIssue.Format, subtitleTrackIssue(MimeTypes.APPLICATION_MEDIA3_CUES, MimeTypes.TEXT_VTT, supported = false))
    }
}
