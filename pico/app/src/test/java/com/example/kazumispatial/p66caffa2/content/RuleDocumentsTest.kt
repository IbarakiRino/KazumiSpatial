package com.example.kazumispatial.p66caffa2.content

import java.nio.charset.MalformedInputException
import org.junit.Assert.assertEquals
import org.junit.Test

class RuleDocumentsTest {
    @Test
    fun readsUtf8AtTheUtf16Limit() {
        val json = "[\"${"星🌟".repeat(50_000)}\"]"
        assertEquals(json, readRuleDocumentText(json.byteInputStream(), limit = json.length))
    }

    @Test(expected = RuleDocumentTooLarge::class)
    fun rejectsOneMoreUtf16UnitEvenWhenItIsPartOfASupplementaryCharacter() {
        readRuleDocumentText("星🌟".byteInputStream(), limit = 2)
    }

    @Test(expected = MalformedInputException::class)
    fun rejectsMalformedUtf8BeforeReturningPartialJson() {
        readRuleDocumentText(byteArrayOf(0x5b, 0xc3.toByte(), 0x5d).inputStream())
    }
}
