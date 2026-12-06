package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackControlsTest {
    @Test
    fun draggingOnlyPreviewsAndCompletionSeeksOnce() {
        val preview = SliderPreview()
        val seeks = mutableListOf<Long>()
        val seek: (Float) -> Unit = { fraction -> seeks += requireNotNull(playbackPosition(fraction, 180_000L)) }

        preview.update(0.15f)
        preview.update(0.75f)
        assertEquals(0.75f, preview.value)
        assertTrue(seeks.isEmpty())

        preview.commit(preview.revision, seek)
        preview.commit(preview.revision, seek)
        assertEquals(listOf(135_000L), seeks)
        assertNull(preview.value)
    }

    @Test
    fun canceledGestureAndUnchangedValueDoNotSeek() {
        val preview = SliderPreview()
        val seeks = mutableListOf<Float>()
        preview.update(0.9f)
        preview.cancel()
        preview.commit(preview.revision) { seeks += it }

        preview.update(Float.NaN)
        preview.commit(preview.revision) { seeks += it }
        assertTrue(seeks.isEmpty())
    }

    @Test
    fun delayedCompletionDoesNotCommitASecondGesture() {
        val preview = SliderPreview()
        val seeks = mutableListOf<Float>()
        preview.update(0.4f)
        val canceledRevision = preview.revision
        preview.cancel()
        preview.update(0.5f)
        preview.commit(canceledRevision) { seeks += it }
        assertTrue(seeks.isEmpty())
        preview.commit(preview.revision) { seeks += it }
        assertEquals(listOf(0.5f), seeks)
    }

    @Test
    fun fractionAndTimeStayWithinTheCurrentDuration() {
        assertNull(playbackPosition(0.5f, 0L))
        assertNull(playbackPosition(Float.POSITIVE_INFINITY, 500L))
        assertEquals(0L, playbackPosition(-0.4f, 1_000L))
        assertEquals(1_000L, playbackPosition(1.2f, 1_000L))
        assertEquals(250L, playbackPosition(0.25f, 1_000L))
        assertEquals(0.25f, playbackFraction(250L, 1_000L), 0f)
        assertEquals(0f, playbackFraction(1_000L, 0L), 0f)
        assertEquals(1f, playbackFraction(2_000L, 1_000L), 0f)
    }
}
