package com.example.kazumispatial.p66caffa2.content

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.SAXException

class LocalDanmakuDocumentTest {
    @Test
    fun readsStandardBilibiliCommentsWithTheirTimeModeAndColor() {
        val document = "\uFEFF" + """
            <?xml version="1.0" encoding="UTF-8"?>
            <i>
                <chatserver>chat.bilibili.example</chatserver>
                <d p="1.234,1,25,1122867,0,0,user,1">你好 &amp; test</d>
                <d p="2,4,25,16777215,0,0,user,2">Bottom</d>
                <d p="2.5,5,25,0,0,0,user,3"><![CDATA[Top <3]]></d>
                <d p="3,2,18,255,0,0,user,4">Also scrolling</d>
            </i>
        """.trimIndent()
        assertEquals(
            listOf(
                DanmakuCue(1234, 1, 0xFF112233L, "你好 & test"),
                DanmakuCue(2000, 4, 0xFFFFFFFFL, "Bottom"),
                DanmakuCue(2500, 5, 0xFF000000L, "Top <3"),
                DanmakuCue(3000, 1, 0xFF0000FFL, "Also scrolling"),
            ),
            parseLocalDanmakuXml(document),
        )
    }

    @Test
    fun skipsInvalidUnsupportedAndBlankComments() {
        val document = """
            <i>
                <d p="-1,1,25,0">negative</d>
                <d p="Infinity,1,25,0">infinite</d>
                <d p="1,6,25,0">reverse</d>
                <d p="1,7,25,0">advanced</d>
                <d p="1,1,25,16777216">invalid color</d>
                <d p="1,1,25,0">   </d>
                <d>missing fields</d>
            </i>
        """.trimIndent()
        assertTrue(parseLocalDanmakuXml(document).isEmpty())
    }

    @Test
    fun rejectsDoctypeBeforeAnyExternalEntityCanBeResolved() {
        val document = """
            <!DOCTYPE i [<!ENTITY disclosure SYSTEM "urn:local-danmaku-test">]>
            <i><d p="1,1,25,0">&disclosure;</d></i>
        """.trimIndent()
        assertThrows(IOException::class.java) { parseLocalDanmakuXml(document) }
        assertThrows(SAXException::class.java) { parseLocalDanmakuXml("<not-danmaku/>") }
        assertThrows(SAXException::class.java) { parseLocalDanmakuXml("<i><d></i>") }
    }

    @Test
    fun boundsDocumentSizeEntryCountAndTextWithoutSplittingSurrogates() {
        val text = "a".repeat(119) + "🙂"
        val document = """<i><d p="1,1,25,0">$text</d></i>"""
        assertEquals("a".repeat(119), parseLocalDanmakuXml(document).single().text)
        val entry = """<d p="1,1,25,0">text</d>"""
        assertThrows(LocalDanmakuTooLarge::class.java) {
            parseLocalDanmakuXml("<i>" + entry.repeat(30_001) + "</i>")
        }
        assertThrows(LocalDanmakuTooLarge::class.java) {
            parseLocalDanmakuXml(" ".repeat(8 * 1024 * 1024 + 1))
        }
    }
}
