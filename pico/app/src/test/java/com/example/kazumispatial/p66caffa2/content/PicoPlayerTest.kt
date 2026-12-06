package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PicoPlayerTest {
    @Test
    fun pastedLinkKeepsSignedQueriesAndAcceptsExtensionlessMp4Endpoints() {
        assertEquals(
            "http://example.test/download?signature=a%2Fb",
            picoPlayerInputUrl(" HTTP://example.test/download?signature=a%2Fb#section "),
        )
    }

    @Test
    fun pastedLinkRejectsPlaylistsEmbeddedCredentialsAndLocalPaths() {
        for (input in listOf(
            "https://example.test/playlist.M3U8?filename=movie.mp4",
            "https://example.test/live.mpd",
            "https://user:password@example.test/movie.mp4",
            "file:///sdcard/movie.mp4",
            "content://media/external/video/media/1",
        )) {
            assertNull(input, picoPlayerInputUrl(input))
        }
    }

    @Test
    fun currentMediaHandoffUsesTheMp4UrlWithoutItsPlaybackHeaders() {
        val url = "https://example.test/video.MP4?signature=a%2Fb"
        fun source(mediaUrl: String, hls: Boolean = false, referer: String? = null) =
            requireNotNull(StreamRequest.from(WatchMedia(mediaUrl, hls, null, referer)))

        assertEquals(url, source(url).picoPlayerUrl())
        assertNull(source(url, hls = true).picoPlayerUrl())
        assertEquals(url, source(url, referer = "https://example.test/").picoPlayerUrl())
        assertNull(source("https://example.test/play?file=video.mp4").picoPlayerUrl())
    }
}
