package com.example.kazumispatial.p66caffa2.content

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StreamRequestTest {
    @Test
    fun keepsSignedMediaQueryAndSetsExtensionlessHlsHint() {
        val request = StreamRequest.from(
            WatchMedia("HTTPS://example.test/stream?signature=a%2Fb#ignored", true, null, null),
        )!!

        assertEquals("https://example.test/stream?signature=a%2Fb", request.url)
        assertEquals(MimeTypes.APPLICATION_M3U8, request.mimeType)
    }

    @Test
    fun infersHlsFromThePathAndLeavesProgressiveMetadataUnset() {
        val playlist = StreamRequest.from(WatchMedia("https://example.test/stream.M3U8?a=1", false, null, null))
        val progressive = StreamRequest.from(WatchMedia("https://example.test/episode.mp4", false, null, null))

        assertEquals(MimeTypes.APPLICATION_M3U8, playlist?.mimeType)
        assertNotNull(progressive)
        assertNull(progressive?.mimeType)
    }

    @Test
    fun rejectsEmbeddedCredentialsLocalFileUrlsAndNonLoopbackCleartext() {
        val unsafeUrls = listOf(
            "file:///sdcard/episode.mp4",
            "asset:///poc_m01.mp4",
            "https://user:password@example.test/episode.mp4",
            "http://example.test/episode.mp4",
            "http://127.0.0.1.example.test/episode.mp4",
            "https:///episode.mp4",
            "https://example.test:70000/episode.mp4",
        )

        for (url in unsafeUrls) {
            assertNull("Rejected $url", StreamRequest.from(WatchMedia(url, false, null, null)))
        }
        // Android network security still decides whether this test endpoint can be reached.
        assertNotNull(StreamRequest.from(WatchMedia("http://127.0.0.1:8765/episode.mp4", false, null, null)))
    }

    @Test
    fun onlyForwardsCleanUserAgentAndReferrerHeaders() {
        val request = StreamRequest.from(
            WatchMedia(
                "https://example.test/episode.mp4",
                false,
                "Kazumi Player",
                "https://series.test/艾迪?session=private#note",
            ),
        )!!
        val invalid = StreamRequest.from(
            WatchMedia(
                "https://example.test/episode.mp4",
                false,
                "Kazumi\r\nCookie: shared",
                "https://user:password@series.test/episode",
            ),
        )!!

        assertEquals(
            mapOf("User-Agent" to "Kazumi Player", "Referer" to "https://series.test/%E8%89%BE%E8%BF%AA"),
            request.headers,
        )
        assertEquals(emptyMap<String, String>(), invalid.headers)
    }
}
