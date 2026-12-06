package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogCoverTest {
    @Test
    fun acceptsBangumiOriginalAndResizeUrls() {
        val original = "https://lain.bgm.tv/pic/cover/l/c2/4c/253_jJJj9.jpg"
        val resized = "https://lain.bgm.tv/r/100x100/pic/cover/l/c2/4c/253_jJJj9.jpg"

        assertEquals(original, catalogCoverUri(original)?.toString())
        assertEquals(resized, catalogCoverUri(resized)?.toString())
        assertEquals(
            original,
            catalogCoverUri("HTTPS://LAIN.BGM.TV:443/pic/cover/l/c2/4c/253_jJJj9.jpg")?.toString(),
        )
    }

    @Test
    fun rejectsUnsafeOriginsAndUserInformation() {
        val path = "/pic/cover/l/c2/4c/253_jJJj9.jpg"
        for (source in listOf(
            "http://lain.bgm.tv$path",
            "https://lain.bgm.tv.example.test$path",
            "https://lain.bgm.tv:8080$path",
            "https://user@lain.bgm.tv$path",
            "https://lain.bgm.tv@other.example.test$path",
            "file://$path",
        )) {
            assertNull(source, catalogCoverUri(source))
        }
    }

    @Test
    fun rejectsOtherResourcesAndAdditionalUrlData() {
        for (path in listOf(
            "/video/episode.mp4",
            "/pic/cover/l/episode.mp4",
            "/pic/cover/l/../smiles/icon.png",
            "/pic/cover/l/%2e%2e/smiles/icon.png",
            "/pic/cover/l/icon.png?token=example",
            "/pic/cover/l/icon.png#fragment",
        )) {
            assertNull(path, catalogCoverUri("https://lain.bgm.tv$path"))
        }
        assertNull(catalogCoverUri(null))
    }
}
