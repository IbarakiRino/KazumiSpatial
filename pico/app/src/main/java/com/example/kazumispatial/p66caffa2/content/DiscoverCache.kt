package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import android.util.AtomicFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal interface DiscoverCache {
    suspend fun load(): List<CatalogSubject>
    suspend fun save(subjects: List<CatalogSubject>)
}

internal class DiskDiscoverCache(context: Context) : DiscoverCache {
    private val file = AtomicFile(File(context.cacheDir, "bangumi-discover-v1.json"))

    override suspend fun load(): List<CatalogSubject> = withContext(Dispatchers.IO) {
        runCatching {
            val catalog = JSONArray(file.readFully().toString(Charsets.UTF_8))
            (0 until minOf(catalog.length(), 24)).mapNotNull { index ->
                val entry = catalog.getJSONObject(index)
                val id = entry.getLong("id")
                if (id <= 0) null else CatalogSubject(
                    id = id,
                    title = entry.getString("title"),
                    localizedTitle = entry.getString("localizedTitle"),
                    summary = entry.getString("summary"),
                    coverUrl = if (entry.isNull("coverUrl")) null else entry.getString("coverUrl"),
                )
            }.distinctBy(CatalogSubject::id)
        }.getOrDefault(emptyList())
    }

    override suspend fun save(subjects: List<CatalogSubject>) {
        withContext(Dispatchers.IO) {
            runCatching {
                val catalog = JSONArray()
                subjects.take(24).forEach { subject ->
                    catalog.put(JSONObject().apply {
                        put("id", subject.id)
                        put("title", subject.title)
                        put("localizedTitle", subject.localizedTitle)
                        put("summary", subject.summary)
                        put("coverUrl", subject.coverUrl ?: JSONObject.NULL)
                    })
                }
                val stream = file.startWrite()
                try {
                    stream.write(catalog.toString().toByteArray(Charsets.UTF_8))
                    file.finishWrite(stream)
                } catch (failure: Exception) {
                    file.failWrite(stream)
                    throw failure
                }
            }
        }
    }
}
