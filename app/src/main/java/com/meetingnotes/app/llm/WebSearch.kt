package com.meetingnotes.app.llm

import android.text.Html
import com.meetingnotes.app.util.HttpClients
import com.meetingnotes.app.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class SearchResult(
    val title: String,
    val url: String,
    val snippet: String,
)

interface SearchProvider {
    suspend fun search(query: String): Result<List<SearchResult>>
}

/**
 * Free DuckDuckGo grounding (no API key):
 * 1) official Instant Answer API (quick facts), 2) html.duckduckgo.com scrape
 * fallback for general web results. Guardrails: bounded per-query cache (10 min,
 * max 64 entries), global ~1 query/sec throttle, shared OkHttp pool. The endpoint is
 * unofficial, so results can occasionally be empty/429 — callers must degrade gracefully.
 */
class DuckDuckGoSearchProvider(
    private val clientOverride: OkHttpClient? = null,
    private val instantBaseUrl: String = "https://api.duckduckgo.com/",
    private val htmlBaseUrl: String = "https://html.duckduckgo.com/html/",
    private val clock: () -> Long = { System.currentTimeMillis() },
) : SearchProvider {

    private val client: OkHttpClient get() = clientOverride ?: HttpClients.api

    override suspend fun search(query: String): Result<List<SearchResult>> = runCatchingCancellable {
        val clean = query.trim().take(300)
        require(clean.isNotBlank()) { "Empty search query" }
        cached(clean)?.let { return@runCatchingCancellable it }
        throttle()
        withContext(Dispatchers.IO) {
            val results = instantAnswer(clean).ifEmpty { htmlSearch(clean) }
            if (results.isNotEmpty()) {
                putCache(clean, results)
            }
            results
        }
    }

    private fun cached(query: String): List<SearchResult>? = synchronized(cacheLock) {
        val now = clock()
        evictExpiredLocked(now)
        val entry = cache[query.lowercase()] ?: return null
        if (now - entry.first < CACHE_TTL_MS) entry.second else null
    }

    private fun putCache(query: String, results: List<SearchResult>) = synchronized(cacheLock) {
        val now = clock()
        evictExpiredLocked(now)
        val key = query.lowercase()
        while (cache.size >= MAX_CACHE_ENTRIES && !cache.containsKey(key)) {
            val oldestKey = cache.entries.minByOrNull { it.value.first }?.key ?: break
            cache.remove(oldestKey)
        }
        cache[key] = now to results
    }

    private fun evictExpiredLocked(now: Long) {
        val it = cache.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value.first >= CACHE_TTL_MS) {
                it.remove()
            }
        }
    }

    private suspend fun throttle() {
        val waitMs = synchronized(cacheLock) {
            val now = clock()
            val wait = (lastQueryAtMs + MIN_QUERY_INTERVAL_MS - now).coerceAtLeast(0)
            lastQueryAtMs = now + wait
            wait
        }
        if (waitMs > 0) delay(waitMs)
    }

    private suspend fun instantAnswer(query: String): List<SearchResult> {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val request = Request.Builder()
                .url("${instantBaseUrl}?q=$encoded&format=json&no_html=1&skip_disambig=1")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            val (code, body) = fetch(request)
            if (code !in 200..299) return emptyList()
            val json = JSONObject(body)
            val text = json.optString("AbstractText").trim()
            if (text.isEmpty()) return emptyList()
            val title = json.optString("Heading").trim().ifBlank { "DuckDuckGo result" }
            val url = json.optString("AbstractURL").trim().ifBlank { "https://duckduckgo.com/?q=$encoded" }
            return listOf(SearchResult(title, url, text.take(400)))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // A broken/empty Instant Answer response (malformed JSON, timeout, etc.)
            // must fall through to the HTML endpoint instead of failing the whole search.
            emptyList()
        }
    }

    private suspend fun htmlSearch(query: String): List<SearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url("${htmlBaseUrl}?q=$encoded")
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        val (code, html) = fetch(request)
        if (code !in 200..299) return emptyList()
        val anchors = Regex(
            "<a\\b[^>]*class=\"result__a\"[^>]*>.*?</a>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        ).findAll(html).toList()
        val snippets = Regex(
            "<a\\b[^>]*class=\"result__snippet\"[^>]*>.*?</a>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        ).findAll(html).map { stripTags(it.value) }.toList()
        return anchors.mapIndexedNotNull { index, match ->
            val tag = match.value
            val href = Regex("href=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: return@mapIndexedNotNull null
            val title = stripTags(tag)
            if (title.isBlank()) return@mapIndexedNotNull null
            SearchResult(
                title = title.take(160),
                url = cleanResultUrl(href),
                snippet = snippets.getOrNull(index).orEmpty().take(300),
            )
        }.take(5)
    }

    /**
     * Enqueued OkHttp call that reads the body on the callback thread and cancels
     * the socket immediately on coroutine cancellation, so a slow response body
     * cannot keep a cancelled search blocked.
     */
    private suspend fun fetch(request: Request): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (cont.isActive) cont.resume(resp.code to body)
                    }
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resumeWithException(t)
                }
            }
        })
    }

    private fun cleanResultUrl(href: String): String {
        val uddg = Regex("[?&]uddg=([^&]+)")
            .find(href.replace("&amp;", "&"))?.groupValues?.get(1)
        return if (uddg != null) {
            runCatching { URLDecoder.decode(uddg, "UTF-8") }.getOrDefault(href)
        } else if (href.startsWith("//")) {
            "https:$href"
        } else {
            href
        }
    }

    private fun stripTags(fragment: String): String {
        val viaHtml = runCatching {
            @Suppress("DEPRECATION")
            Html.fromHtml(fragment, Html.FROM_HTML_MODE_COMPACT)?.toString()
        }.getOrNull()
        return (viaHtml ?: fragment.replace(Regex("<[^>]+>"), " "))
            .trim()
            .replace(Regex("\\s+"), " ")
    }

    internal companion object {
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android) MeetingNotes/1.0"
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        const val MIN_QUERY_INTERVAL_MS = 1_000L
        const val MAX_CACHE_ENTRIES = 64
        val cacheLock = Any()
        val cache = ConcurrentHashMap<String, Pair<Long, List<SearchResult>>>()
        @Volatile var lastQueryAtMs: Long = 0L

        internal fun resetStateForTests() = synchronized(cacheLock) {
            cache.clear()
            lastQueryAtMs = 0L
        }
    }
}
