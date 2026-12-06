package com.example.kazumispatial.p66caffa2.content

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import kotlin.math.roundToLong

private const val MAX_XML_CHARS = 8 * 1024 * 1024
private const val MAX_ENTRIES = 30_000
private const val MAX_COMMENT_CHARS = 120

internal class LocalDanmakuTooLarge : IOException()

internal suspend fun readLocalDanmaku(context: Context, uri: Uri): List<DanmakuCue> =
    runInterruptible(Dispatchers.IO) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw IOException()
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
        val document = try {
            input.use { readRuleDocumentText(it, MAX_XML_CHARS) }
        } catch (_: RuleDocumentTooLarge) {
            throw LocalDanmakuTooLarge()
        }
        parseLocalDanmakuXml(document)
    }

internal fun parseLocalDanmakuXml(document: String): List<DanmakuCue> {
    if (document.length > MAX_XML_CHARS) throw LocalDanmakuTooLarge()
    // XML only permits the exact declaration token. Reject DTDs before SAX can process them.
    if ("<!DOCTYPE" in document) throw IOException("Comment XML cannot contain a DTD")
    val comments = DanmakuXmlHandler()
    val reader = SAXParserFactory.newInstance().newSAXParser().xmlReader
    reader.contentHandler = comments
    reader.errorHandler = comments
    reader.entityResolver = org.xml.sax.EntityResolver { _, _ ->
        throw SAXException("External entities are not supported")
    }
    reader.parse(InputSource(StringReader(document.removePrefix("\uFEFF"))))
    return comments.cues
}

private class DanmakuXmlHandler : DefaultHandler() {
    val cues = mutableListOf<DanmakuCue>()
    private val text = StringBuilder(MAX_COMMENT_CHARS)
    private var pending: CueFields? = null
    private var depth = 0
    private var entries = 0

    override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
        depth++
        if (depth == 1 && qName != "i") throw SAXException("Expected a Bilibili comment document")
        if (depth == 2 && qName == "d") {
            if (++entries > MAX_ENTRIES) throw LocalDanmakuTooLarge()
            text.clear()
            pending = attributes.getValue("p")?.let(::parseCueFields)
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (pending == null) return
        val count = minOf(length, MAX_COMMENT_CHARS - text.length)
        if (count > 0) text.append(ch, start, count)
    }

    override fun endElement(uri: String?, localName: String?, qName: String) {
        if (depth == 2 && qName == "d") {
            val fields = pending
            if (fields != null) {
                val message = text.toString().trim().dropLastWhile(Char::isHighSurrogate)
                if (message.isNotEmpty()) {
                    cues += DanmakuCue(fields.timeMs, fields.kind, fields.colorArgb, message)
                }
            }
            pending = null
        }
        depth--
    }

    override fun error(e: SAXParseException): Unit = throw e

    override fun fatalError(e: SAXParseException): Unit = throw e
}

private data class CueFields(val timeMs: Long, val kind: Long, val colorArgb: Long)

private fun parseCueFields(value: String): CueFields? {
    val fields = value.split(',', limit = 5)
    val timeMs = (fields.getOrNull(0)?.toDoubleOrNull() ?: return null) * 1_000
    if (!timeMs.isFinite() || timeMs < 0 || timeMs >= Long.MAX_VALUE.toDouble()) return null
    val kind = when (fields.getOrNull(1)?.toIntOrNull()) {
        1, 2, 3 -> 1L
        4 -> 4L
        5 -> 5L
        else -> return null
    }
    val color = fields.getOrNull(3)?.toLongOrNull() ?: return null
    if (color !in 0L..0xFFFFFFL) return null
    return CueFields(timeMs.roundToLong(), kind, 0xFF000000L or color)
}
