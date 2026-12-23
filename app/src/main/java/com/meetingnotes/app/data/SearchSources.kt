package com.meetingnotes.app.data

import org.json.JSONArray
import org.json.JSONObject

/** One persisted web source shown under a Galadriel answer (numbered like [1], [2]). */
data class SearchSource(
    val title: String,
    val url: String,
    val snippet: String = "",
)

/** Compact JSON codec for the `searchSourcesJson` column on participant_events. */
object SearchSourcesCodec {
    private const val MAX_SOURCES = 8

    fun encode(sources: List<SearchSource>): String? {
        val clean = sources
            .filter { it.url.isNotBlank() }
            .take(MAX_SOURCES)
        if (clean.isEmpty()) return null
        val arr = JSONArray()
        clean.forEach { source ->
            arr.put(
                JSONObject()
                    .put("title", source.title.trim().take(200))
                    .put("url", source.url.trim().take(1_000))
                    .put("snippet", source.snippet.trim().take(400))
            )
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<SearchSource> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url").trim()
                    if (url.isEmpty()) continue
                    val title = obj.optString("title").trim()
                    add(
                        SearchSource(
                            title = title.ifBlank { url },
                            url = url,
                            snippet = obj.optString("snippet").trim(),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
