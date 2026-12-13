package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

internal data class SourceFollow(val ruleId: String, val ruleName: String, val match: WatchMatch) {
    val key: String get() = "${ruleId.length}:$ruleId${match.source}"
}

internal class SourceFollows(context: Context) {
    private val preferences = context.getSharedPreferences("source_follows", Context.MODE_PRIVATE)

    var entries by mutableStateOf(load())
        private set

    fun contains(follow: SourceFollow): Boolean = entries.any { it.key == follow.key }

    fun toggle(follow: SourceFollow) {
        if (contains(follow)) remove(follow) else save(listOf(follow) + entries)
    }

    fun remove(follow: SourceFollow) {
        if (contains(follow)) save(entries.filterNot { it.key == follow.key })
    }

    private fun save(next: List<SourceFollow>) {
        val stored = JSONArray()
        for (entry in next) {
            stored.put(JSONObject().apply {
                put("ruleId", entry.ruleId)
                put("ruleName", entry.ruleName)
                put("title", entry.match.title)
                put("source", entry.match.source)
            })
        }
        preferences.edit { putString(ENTRIES_KEY, stored.toString()) }
        entries = next
    }

    private fun load(): List<SourceFollow> {
        val stored = runCatching { JSONArray(preferences.getString(ENTRIES_KEY, null) ?: "[]") }
            .getOrElse { return emptyList() }
        return buildList {
            for (index in 0 until stored.length()) {
                val entry = stored.optJSONObject(index) ?: continue
                val ruleId = (entry.opt("ruleId") as? String)?.takeIf(String::isNotBlank) ?: continue
                val source = (entry.opt("source") as? String)?.takeIf(String::isNotBlank) ?: continue
                val ruleName = (entry.opt("ruleName") as? String).orEmpty().ifBlank { ruleId }
                val title = (entry.opt("title") as? String).orEmpty().ifBlank { ruleName }
                add(SourceFollow(ruleId, ruleName, WatchMatch(title, source)))
            }
        }.distinctBy(SourceFollow::key)
    }

    private companion object {
        const val ENTRIES_KEY = "entries_v1"
    }
}
