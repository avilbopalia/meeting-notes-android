package com.meetingnotes.app.llm

import com.meetingnotes.app.data.MinutesTemplate
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class OpenCodeGoSummarizerTest {
    private lateinit var serverSocket: ServerSocket
    private lateinit var baseUrl: String
    private val running = AtomicBoolean(true)
    private val executor = Executors.newCachedThreadPool()
    private val recordedRequests = CopyOnWriteArrayList<CapturedRequest>()
    private val handlerRef = AtomicReference<(CapturedRequest) -> ServerResponse>()

    private data class CapturedRequest(
        val method: String,
        val path: String,
        val authHeader: String?,
        val body: String,
    )

    private data class ServerResponse(
        val status: Int,
        val body: String,
    )

    @Before
    fun setUp() {
        serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        baseUrl = "http://127.0.0.1:${serverSocket.localPort}/v1"
        executor.execute {
            while (running.get()) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: SocketException) {
                    break
                }
                executor.execute { handleClient(socket) }
            }
        }
    }

    @After
    fun tearDown() {
        running.set(false)
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            val input = BufferedInputStream(s.getInputStream())
            val requestLine = readLineCrLf(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val path = parts[1].substringBefore('?')

            val headers = linkedMapOf<String, String>()
            while (true) {
                val line = readLineCrLf(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[name] = value
                }
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val n = input.read(bodyBytes, offset, contentLength - offset)
                if (n <= 0) break
                offset += n
            }

            val captured = CapturedRequest(
                method = method,
                path = path,
                authHeader = headers["authorization"],
                body = String(bodyBytes, 0, offset, Charsets.UTF_8),
            )
            recordedRequests += captured

            val resp = handlerRef.get().invoke(captured)
            val payload = resp.body.toByteArray(Charsets.UTF_8)
            val statusText = when (resp.status) {
                200 -> "OK"
                400 -> "Bad Request"
                401 -> "Unauthorized"
                429 -> "Too Many Requests"
                500 -> "Internal Server Error"
                503 -> "Service Unavailable"
                else -> "Status"
            }
            val head = buildString {
                append("HTTP/1.1 ").append(resp.status).append(' ').append(statusText).append("\r\n")
                append("Content-Type: application/json; charset=utf-8\r\n")
                append("Content-Length: ").append(payload.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.US_ASCII)

            s.getOutputStream().apply {
                write(head)
                write(payload)
                flush()
            }
        }
    }

    private fun readLineCrLf(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            out.write(b)
            prev = b
        }
    }

    private fun chatSuccessBody(content: String): String =
        JSONObject().put(
            "choices",
            JSONArray().put(
                JSONObject().put(
                    "message",
                    JSONObject().put("content", content),
                )
            )
        ).toString()

    @Test
    fun summarizeSendsCustomInstructionAndParsesMinutes() = runBlocking {
        handlerRef.set {
            val content = JSONObject()
                .put("title", "Architecture Sync")
                .put("summary", JSONArray().put("Reviewed caching"))
                .put("decisions", JSONArray().put("Ship v1"))
                .put("action_items", JSONArray())
                .put("open_questions", JSONArray())
                .put("follow_ups", JSONArray())
                .toString()
            ServerResponse(200, chatSuccessBody(content))
        }

        val summarizer = OpenCodeGoSummarizer(
            baseUrl = "$baseUrl/chat/completions",
            model = "test-model",
            apiKeyProvider = { "sk-test-123" },
            minutesTemplate = MinutesTemplate.STANDUP,
            customPromptInstruction = "Highlight blockers first",
        )

        val result = summarizer.summarize(
            transcript = "[0:05] Alice: Caching is ready.",
            previousRollingMarkdown = null,
            isFinal = true,
        )

        assertTrue(result.isSuccess)
        val minutes = result.getOrThrow()
        assertEquals("Architecture Sync", minutes.title)
        assertEquals(listOf("Reviewed caching"), minutes.summary)

        assertEquals(1, recordedRequests.size)
        val req = recordedRequests[0]
        assertEquals("/v1/chat/completions", req.path)
        assertEquals("Bearer sk-test-123", req.authHeader)

        val json = JSONObject(req.body)
        assertEquals("test-model", json.getString("model"))
        assertTrue(json.has("response_format"))
        val systemMsg = json.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(systemMsg.contains("Custom instruction: Highlight blockers first"))
        assertTrue(systemMsg.contains("Template: ${MinutesTemplate.STANDUP.instruction}"))
    }

    @Test
    fun summarizeRetriesWithoutJsonModeWhenResponseFormatRejected() = runBlocking {
        handlerRef.set { req ->
            val body = JSONObject(req.body)
            if (body.has("response_format")) {
                ServerResponse(400, """{"error":{"message":"response_format json_object is not supported"}}""")
            } else {
                ServerResponse(200, chatSuccessBody("""{"title":"Fallback","summary":["Worked"]}"""))
            }
        }

        val summarizer = OpenCodeGoSummarizer(
            baseUrl = baseUrl,
            model = "test-model",
            apiKeyProvider = { "sk-test" },
        )
        val result = summarizer.summarize("Transcript text", null, isFinal = true)
        assertTrue(result.isSuccess)
        assertEquals("Fallback", result.getOrThrow().title)
        assertEquals(2, recordedRequests.size)
        assertTrue(JSONObject(recordedRequests[0].body).has("response_format"))
        assertFalse(JSONObject(recordedRequests[1].body).has("response_format"))
    }

    @Test
    fun retryabilityDistinguishesTransientAndFatalFailures() = runBlocking {
        val retryableCodes = listOf(500, 429, 408)
        for (code in retryableCodes) {
            handlerRef.set { ServerResponse(code, """{"error":{"message":"busy $code"}}""") }
            val summarizer = OpenCodeGoSummarizer(baseUrl, "m", { "sk-test" })
            val err = summarizer.summarize("Hello", null, true).exceptionOrNull() as LlmException
            assertEquals("status $code", code, err.statusCode)
            assertTrue("expected retryable for HTTP $code", err.isRetryable)
        }

        val nonRetryableCodes = listOf(401, 400)
        for (code in nonRetryableCodes) {
            handlerRef.set { ServerResponse(code, """{"error":{"message":"rejected $code"}}""") }
            val summarizer = OpenCodeGoSummarizer(baseUrl, "m", { "sk-test" })
            val err = summarizer.summarize("Hello", null, true).exceptionOrNull() as LlmException
            assertEquals("status $code", code, err.statusCode)
            assertFalse("expected non-retryable for HTTP $code", err.isRetryable)
        }

        val badUrlSummarizer = OpenCodeGoSummarizer("http://remote.example.com/v1", "m", { "sk-test" })
        val badUrlErr = badUrlSummarizer.summarize("Hello", null, true).exceptionOrNull() as LlmException
        assertNull(badUrlErr.statusCode)
        assertFalse(badUrlErr.isRetryable)

        val blankKeySummarizer = OpenCodeGoSummarizer(baseUrl, "m", { "   " })
        val blankKeyErr = blankKeySummarizer.summarize("Hello", null, true).exceptionOrNull() as LlmException
        assertNull(blankKeyErr.statusCode)
        assertFalse(blankKeyErr.isRetryable)
    }

    @Test
    fun generateChaptersSkipsEntriesWithoutValidStartMs() = runBlocking {
        handlerRef.set {
            val payload = JSONObject().put(
                "chapters",
                JSONArray()
                    .put(JSONObject().put("title", "Missing timestamp"))
                    .put(JSONObject().put("title", "Negative timestamp").put("startMs", -5L))
                    .put(JSONObject().put("title", "   ").put("startMs", 1_000L))
                    .put(JSONObject().put("title", "Intro").put("startMs", 0L))
                    .put(JSONObject().put("title", "Roadmap").put("start_ms", 45_000L))
            ).toString()
            ServerResponse(200, chatSuccessBody(payload))
        }

        val summarizer = OpenCodeGoSummarizer(baseUrl, "m", { "sk-test" })
        val result = summarizer.generateChapters("[0] Hello\n[45000] Roadmap")
        assertTrue(result.isSuccess)
        val chapters = result.getOrThrow()
        assertEquals(2, chapters.size)
        assertEquals(Chapter("Intro", 0L), chapters[0])
        assertEquals(Chapter("Roadmap", 45_000L), chapters[1])
    }

    @Test
    fun testConnectionHandlesSuccessAndFailure() = runBlocking {
        handlerRef.set { req ->
            assertEquals("GET", req.method)
            assertEquals("/v1/models", req.path)
            ServerResponse(200, """{"data":[{"id":"m1"},{"id":"m2"}]}""")
        }
        val summarizer = OpenCodeGoSummarizer(baseUrl, "m", { "sk-test" })
        val ok = summarizer.testConnection()
        assertTrue(ok.isSuccess)
        assertEquals("Connected · 2 models available", ok.getOrThrow())

        handlerRef.set { ServerResponse(200, """{"status":"ok"}""") }
        val okNoData = summarizer.testConnection()
        assertTrue(okNoData.isSuccess)
        assertEquals("Connected", okNoData.getOrThrow())

        handlerRef.set { ServerResponse(401, """{"error":{"message":"Invalid key"}}""") }
        val authFail = summarizer.testConnection()
        assertTrue(authFail.isFailure)
        val authErr = authFail.exceptionOrNull() as LlmException
        assertEquals(401, authErr.statusCode)
        assertFalse(authErr.isRetryable)
        assertTrue(authErr.message!!.contains("HTTP 401: Invalid key"))

        handlerRef.set { ServerResponse(503, """{"error":{"message":"Unavailable"}}""") }
        val serverFail = summarizer.testConnection()
        assertTrue(serverFail.isFailure)
        val serverErr = serverFail.exceptionOrNull() as LlmException
        assertEquals(503, serverErr.statusCode)
        assertTrue(serverErr.isRetryable)
    }

    @Test
    fun askAboutMeetingSelectsPromptAndExtractsAnswer() = runBlocking {
        handlerRef.set {
            ServerResponse(200, chatSuccessBody("""{"answer":"Ana will send the quote [0:15]."}"""))
        }
        val summarizer = OpenCodeGoSummarizer(baseUrl, "m", { "sk-test" })

        val single = summarizer.askAboutMeeting(
            question = "Who sends the quote?",
            excerpts = "[0:15] Ana: I will send it.",
            history = null,
            global = false,
        )
        assertEquals("Ana will send the quote [0:15].", single.getOrThrow())
        val singleSystem = JSONObject(recordedRequests[0].body)
            .getJSONArray("messages").getJSONObject(0).getString("content")
        assertEquals(AskPrompt.SYSTEM, singleSystem)

        val global = summarizer.askAboutMeeting(
            question = "Who sends the quote?",
            excerpts = "[Pricing · 0:15] Ana: I will send it.",
            history = "Q: Hi\nA: Hello",
            global = true,
        )
        assertTrue(global.isSuccess)
        val globalSystem = JSONObject(recordedRequests[1].body)
            .getJSONArray("messages").getJSONObject(0).getString("content")
        assertEquals(AskPrompt.GLOBAL_SYSTEM, globalSystem)
    }

    @Test
    fun participantTurnSearchesAndPersistsClickableSources() = runBlocking {
        handlerRef.set {
            val content = if (recordedRequests.size == 1) {
                """{"events":[{"kind":"QUESTION","title":"Release date","body":"When does it ship?","answer":"Not certain"}],"search_query":"android 16 release date"}"""
            } else {
                """{"events":[{"kind":"QUESTION","title":"Release date","body":"When does it ship?","answer":"It shipped in June [1]."}]}"""
            }
            ServerResponse(200, chatSuccessBody(content))
        }
        val fakeSearch = object : SearchProvider {
            override suspend fun search(query: String): Result<List<SearchResult>> =
                Result.success(listOf(SearchResult("Android 16", "https://example.com/android16", "Released in June")))
        }
        val summarizer = OpenCodeGoSummarizer(
            baseUrl = baseUrl,
            model = "m",
            apiKeyProvider = { "sk-test" },
            searchProvider = fakeSearch,
            searchThrottle = SearchThrottle { 0L },
        )

        val result = summarizer.participantTurn(
            recentTranscript = "Alice: When does Android 16 ship?",
            contextSummaryMarkdown = null,
            previousEventBodies = emptyList(),
            summonedQuestion = null,
        )

        assertTrue(result.isSuccess)
        val events = result.getOrThrow()
        assertEquals(1, events.size)
        assertEquals("It shipped in June [1].", events[0].answer)
        assertEquals("android 16 release date", events[0].searchQuery)
        assertEquals(1, events[0].searchSources.size)
        assertEquals("Android 16", events[0].searchSources[0].title)
        assertEquals("https://example.com/android16", events[0].searchSources[0].url)
        assertEquals(2, recordedRequests.size)
        val secondUser = JSONObject(recordedRequests[1].body)
            .getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue(secondUser.contains("Web search results for"))
        assertTrue(secondUser.contains("https://example.com/android16"))
    }
}
