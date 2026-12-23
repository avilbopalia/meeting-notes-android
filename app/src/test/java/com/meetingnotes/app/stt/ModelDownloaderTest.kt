package com.meetingnotes.app.stt

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class ModelDownloaderTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun verifyFileChecksSizeAndSha256() {
        val file = File(tmp.root, "model.bin")
        val bytes = "verified model bytes".toByteArray()
        file.writeBytes(bytes)
        val sha = ModelDownloader.sha256Hex(bytes)

        assertTrue(ModelDownloader.verifyFile(file, bytes.size.toLong(), sha))
        assertTrue(ModelDownloader.verifyFile(file, bytes.size.toLong(), sha.uppercase()))
        assertTrue(ModelDownloader.verifyFile(file, bytes.size.toLong(), ""))
        assertFalse(ModelDownloader.verifyFile(file, bytes.size.toLong() + 1, sha))
        assertFalse(ModelDownloader.verifyFile(file, bytes.size.toLong(), "0".repeat(64)))
        assertFalse(ModelDownloader.verifyFile(File(tmp.root, "missing.bin"), bytes.size.toLong(), sha))
    }

    @Test
    fun downloadAllVerifiesAndInstallsFile() = runBlocking {
        val payload = ByteArray(32_000) { (it % 251).toByte() }
        val sha = ModelDownloader.sha256Hex(payload)
        val dest = File(tmp.root, "encoder.onnx")
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        val progress = mutableListOf<Pair<Float, String>>()

        ModelDownloader.downloadAll(
            dir = tmp.root,
            targets = listOf(
                DownloadTarget(server.url("/encoder.onnx").toString(), dest, payload.size.toLong(), sha),
            ),
            storageLabel = "test model",
            onProgress = { fraction, name -> progress += fraction to name },
            availableBytes = { Long.MAX_VALUE },
        )

        assertArrayEquals(payload, dest.readBytes())
        assertFalse(File(tmp.root, "encoder.onnx.part").exists())
        assertTrue(progress.isNotEmpty())
        assertEquals(1f, progress.last().first, 0.0001f)
    }

    @Test
    fun downloadAllRejectsChecksumMismatchAndDeletesPart() = runBlocking {
        val payload = "expected bytes".toByteArray()
        val dest = File(tmp.root, "bad.onnx")
        server.enqueue(MockResponse().setBody("tampered bytes"))
        val result = runCatching {
            ModelDownloader.downloadAll(
                dir = tmp.root,
                targets = listOf(
                    DownloadTarget(
                        server.url("/bad.onnx").toString(),
                        dest,
                        "tampered bytes".length.toLong(),
                        ModelDownloader.sha256Hex(payload),
                    ),
                ),
                storageLabel = "test",
                onProgress = { _, _ -> },
                availableBytes = { Long.MAX_VALUE },
            )
        }
        assertTrue(result.isFailure)
        assertFalse(dest.exists())
        assertFalse(File(tmp.root, "bad.onnx.part").exists())
    }

    @Test
    fun downloadAllRejectsIncompleteSizeAndDeletesPart() = runBlocking {
        val dest = File(tmp.root, "short.onnx")
        server.enqueue(MockResponse().setBody("short"))
        val result = runCatching {
            ModelDownloader.downloadAll(
                dir = tmp.root,
                targets = listOf(
                    DownloadTarget(server.url("/short.onnx").toString(), dest, 100L, ""),
                ),
                storageLabel = "test",
                onProgress = { _, _ -> },
                availableBytes = { Long.MAX_VALUE },
            )
        }
        assertTrue(result.isFailure)
        assertFalse(dest.exists())
        assertFalse(File(tmp.root, "short.onnx.part").exists())
    }

    @Test
    fun downloadAllChecksFreeSpaceBeforeDownloading() = runBlocking {
        val dest = File(tmp.root, "space.onnx")
        val result = runCatching {
            ModelDownloader.downloadAll(
                dir = tmp.root,
                targets = listOf(
                    DownloadTarget(server.url("/space.onnx").toString(), dest, 100_000_000L, ""),
                ),
                storageLabel = "test model",
                onProgress = { _, _ -> },
                availableBytes = { 1_000L },
            )
        }
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("Not enough free storage"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun downloadAllSkipsAlreadyVerifiedFile() = runBlocking {
        val payload = "already here".toByteArray()
        val sha = ModelDownloader.sha256Hex(payload)
        val dest = File(tmp.root, "ready.onnx")
        dest.writeBytes(payload)

        ModelDownloader.downloadAll(
            dir = tmp.root,
            targets = listOf(
                DownloadTarget(server.url("/ready.onnx").toString(), dest, payload.size.toLong(), sha),
            ),
            storageLabel = "test",
            onProgress = { _, _ -> },
            availableBytes = { Long.MAX_VALUE },
        )

        assertEquals(0, server.requestCount)
        assertArrayEquals(payload, dest.readBytes())
    }

    @Test
    fun cancellationAbortsDownloadAndCleansPartFile() = runBlocking {
        val payload = ByteArray(64_000) { 7 }
        val dest = File(tmp.root, "cancel.onnx")
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write(payload))
                .setBodyDelay(5, TimeUnit.SECONDS)
        )

        val result = withTimeoutOrNull(300) {
            ModelDownloader.downloadAll(
                dir = tmp.root,
                targets = listOf(
                    DownloadTarget(
                        server.url("/cancel.onnx").toString(),
                        dest,
                        payload.size.toLong(),
                        ModelDownloader.sha256Hex(payload),
                    ),
                ),
                storageLabel = "test",
                onProgress = { _, _ -> },
                availableBytes = { Long.MAX_VALUE },
            )
        }

        assertTrue("download should have been cancelled", result == null)
        assertFalse(dest.exists())
        assertFalse(File(tmp.root, "cancel.onnx.part").exists())
    }
}
