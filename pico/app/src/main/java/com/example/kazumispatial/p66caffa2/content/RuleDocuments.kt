package com.example.kazumispatial.p66caffa2.content

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

// Keep this in sync with SpatialRuleBridge's aggregate backup limit. Dart and
// Kotlin both measure strings in UTF-16 code units.
private const val RULE_BACKUP_CHAR_LIMIT = 128 * (132 * 1024 + 1) + 1

internal class RuleDocumentTooLarge : IOException()

internal suspend fun readRuleDocument(context: Context, uri: Uri): String =
    ruleDocumentOperation(uri) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
        input.use { readRuleDocumentText(it) }
    }

internal suspend fun writeRuleDocument(context: Context, uri: Uri, json: String) {
    if (json.length > RULE_BACKUP_CHAR_LIMIT) throw RuleDocumentTooLarge()
    ruleDocumentOperation(uri) {
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
        OutputStreamWriter(output, Charsets.UTF_8.newEncoder()).use { it.write(json) }
    }
}

private suspend fun <T> ruleDocumentOperation(uri: Uri, operation: () -> T): T =
    runInterruptible(Dispatchers.IO) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw IOException()
        try {
            operation()
        } catch (_: RuleDocumentTooLarge) {
            throw RuleDocumentTooLarge()
        } catch (_: IOException) {
            throw IOException()
        } catch (_: SecurityException) {
            throw IOException()
        } catch (_: IllegalArgumentException) {
            throw IOException()
        }
    }

internal fun readRuleDocumentText(input: InputStream, limit: Int = RULE_BACKUP_CHAR_LIMIT): String {
    val reader = InputStreamReader(input, Charsets.UTF_8.newDecoder())
    val buffer = CharArray(8192)
    val document = StringBuilder()
    while (true) {
        val remaining = limit - document.length
        val count = reader.read(buffer, 0, minOf(buffer.size, remaining + 1))
        if (count == -1) return document.toString()
        if (count > remaining) throw RuleDocumentTooLarge()
        document.append(buffer, 0, count)
    }
}
