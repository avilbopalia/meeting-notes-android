package com.meetingnotes.app.llm

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class WebSearchTest {
    private lateinit var server: MockWebServer
    private var now = 1_000_000L

    @Before
    fun setUp() {
        DuckDuckGoSearchProvider.resetStateForTests()
        server = MockWebServer()
        server.start()
        now = 1_000_000L
    }

    @After
    fun tearDown() {
        DuckDuckGoSearchProvider.resetStateForTests()
        server.shutdown()
    }

    private fun provider(): DuckDuckGoSearchProvider = DuckDuckGoSearchProvider(
        clientOverride = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build(),
        instantBaseUrl = server.url("/instant").toString(),
        htmlBaseUrl = server.url("/html").toString(),
        clock = { now },
    )

    @Test
    fun instantAnswerReturnsParsedResult() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"AbstractText":"A short fact","Heading":"Fact title","AbstractURL":"https://example.com/fact"}"""
            )
        )
        val result = provider().search("what is a fact").getOrThrow()
        assertEquals(1, result.size)
        assertEquals("Fact title", result[0].title)
        assertEquals("https://example.com/fact", result[0].url)
        assertEquals("A short fact", result[0].snippet)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun malformedInstantJsonFallsBackToHtmlResults() = runBlocking {
        server.enqueue(MockResponse().setBody("not valid json"))
        server.enqueue(
            MockResponse().setBody(
                """
                <div class="result">
                  <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fpage">Hello <b>World</b></a>
                  <a class="result__snippet" href="x">A <b>snippet</b> here</a>
                </div>
                """.trimIndent()
            )
        )

        val result = provider().search("hello world").getOrThrow()
        assertEquals(1, result.size)
        assertEquals("Hello World", result[0].title)
        assertEquals("https://example.com/page", result[0].url)
        assertEquals("A snippet here", result[0].snippet)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun nonSuccessfulInstantAnswerFallsBackToHtml() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("oops"))
        server.enqueue(
            MockResponse().setBody(
                """<a class="result__a" href="https://example.org/x">Example</a>"""
            )
        )
        val result = provider().search("fallback test").getOrThrow()
        assertEquals(1, result.size)
        assertEquals("Example", result[0].title)
        assertEquals("https://example.org/x", result[0].url)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun identicalQueryIsServedFromCache() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"AbstractText":"Cached fact","Heading":"Cached","AbstractURL":"https://example.com/c"}"""
            )
        )
        val p = provider()
        val first = p.search("cache me").getOrThrow()
        val second = p.search("  CACHE me  ").getOrThrow()
        assertEquals(first, second)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun blankQueryFails() = runBlocking {
        val result = provider().search("   ")
        assertTrue(result.isFailure)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun cancellationInterruptsSlowResponseBody() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write("delayed".toByteArray()))
                .setBodyDelay(5, TimeUnit.SECONDS)
        )
        val result = withTimeoutOrNull(300) { provider().search("slow search") }
        assertNull(result)
    }
}
