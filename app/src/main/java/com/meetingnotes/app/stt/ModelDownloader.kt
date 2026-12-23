package com.meetingnotes.app.stt

import android.os.StatFs
import com.meetingnotes.app.util.HttpClients
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DownloadTarget(
    val url: String,
    val destFile: File,
    val expectedSize: Long = 0L,
    val expectedSha256: String = "",
)

/**
 * Shared cancellation-safe downloader for STT and diarisation models:
 * - Uses shared [HttpClients.download] pool with async calls so cancellation
 *   aborts the socket immediately instead of waiting for a blocking read
 * - Checks free storage via [StatFs] before downloading
 * - Streams to `.part`, verifies exact size AND SHA-256 before atomic rename
 * - Aborts active socket and deletes `.part` files on cancellation or error
 */
object ModelDownloader {
    private const val FREE_SPACE_MARGIN_BYTES = 50_000_000L
    private const val HASH_CACHE_LIMIT = 128

    /** Verified-file cache keyed by path + size + mtime + expected digest. */
    private val verifiedCache = ConcurrentHashMap<String, Boolean>()

    internal fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * True when [file] exists and matches the pinned size and (when provided)
     * SHA-256 digest. Hash results are cached per file version so UI refreshes
     * don't re-hash hundreds of megabytes every time.
     */
    fun verifyFile(file: File, expectedSize: Long, expectedSha256: String = ""): Boolean {
        if (!file.exists() || !file.isFile) return false
        val length = file.length()
        if (expectedSize > 0L && length != expectedSize) return false
        val digest = expectedSha256.trim()
        if (digest.isEmpty()) return expectedSize > 0L || length > 0L
        val key = "${file.absolutePath}|$length|${file.lastModified()}|${digest.lowercase()}"
        verifiedCache[key]?.let { return it }
        val ok = runCatching { sha256Hex(file).equals(digest, ignoreCase = true) }.getOrDefault(false)
        if (verifiedCache.size >= HASH_CACHE_LIMIT) verifiedCache.clear()
        verifiedCache[key] = ok
        return ok
    }

    suspend fun downloadAll(
        dir: File,
        targets: List<DownloadTarget>,
        storageLabel: String,
        onProgress: (Float, String) -> Unit,
        availableBytes: (File) -> Long = { defaultAvailableBytes(it) },
    ) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val client = HttpClients.download

        val resolvedSizes = targets.associate { target ->
            val known = target.expectedSize.takeIf { it > 0L }
                ?: headSize(target.url)
            target.destFile to known
        }

        val remainingBytes = targets
            .filterNot {
                verifyFile(it.destFile, resolvedSizes[it.destFile] ?: 0L, it.expectedSha256)
            }
            .sumOf { resolvedSizes[it.destFile] ?: 0L }

        if (remainingBytes > 0L) {
            val freeBytes = runCatching { availableBytes(dir) }.getOrDefault(Long.MAX_VALUE)
            require(freeBytes >= remainingBytes + FREE_SPACE_MARGIN_BYTES) {
                "Not enough free storage for $storageLabel: need ~${(remainingBytes / 1_000_000L).coerceAtLeast(1)} MB free"
            }
        }

        val total = resolvedSizes.values.sum().coerceAtLeast(1L)
        var done = targets
            .filter { verifyFile(it.destFile, resolvedSizes[it.destFile] ?: 0L, it.expectedSha256) }
            .sumOf { it.destFile.length() }

        for (target in targets) {
            currentCoroutineContext().ensureActive()
            val expectedForTarget = resolvedSizes[target.destFile] ?: 0L
            if (verifyFile(target.destFile, expectedForTarget, target.expectedSha256)) {
                continue
            }

            val part = File(dir, target.destFile.name + ".part")
            runCatching { if (part.exists()) part.delete() }

            val request = Request.Builder().url(target.url).build()
            val call = client.newCall(request)
            val completionHandle = cancelCallOnCancellation(call)

            var installed = false
            try {
                val response = awaitResponse(call)
                response.use { resp ->
                    check(resp.isSuccessful) {
                        "Download failed for ${target.destFile.name}: HTTP ${resp.code}"
                    }
                    val body = resp.body ?: error("Empty response for ${target.destFile.name}")
                    // Prefer the pinned upstream size over the server's Content-Length;
                    // a wrong/truncated response cannot shrink the expected length.
                    val expected = if (expectedForTarget > 0L) {
                        expectedForTarget
                    } else {
                        body.contentLength().takeIf { it > 0L } ?: 0L
                    }

                    part.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            var downloadedInFile = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                downloadedInFile += n
                                onProgress(
                                    ((done + downloadedInFile).toFloat() / total).coerceIn(0f, 1f),
                                    target.destFile.name,
                                )
                            }
                        }
                    }

                    currentCoroutineContext().ensureActive()
                    if (expected > 0L && part.length() != expected) {
                        error("Incomplete download of ${target.destFile.name}: ${part.length()} of $expected bytes")
                    }
                    val pinnedSha = target.expectedSha256.trim()
                    if (pinnedSha.isNotEmpty()) {
                        val actualSha = sha256Hex(part)
                        if (!actualSha.equals(pinnedSha, ignoreCase = true)) {
                            error("Checksum mismatch for ${target.destFile.name} — download corrupted or tampered")
                        }
                    }
                    if (target.destFile.exists()) {
                        target.destFile.delete()
                    }
                    check(part.renameTo(target.destFile)) {
                        "Could not install downloaded file ${target.destFile.name}"
                    }
                    installed = true
                }
            } catch (e: CancellationException) {
                runCatching { part.delete() }
                throw e
            } catch (e: IOException) {
                // Cancellation aborts the socket with an IOException; surface it as cancellation.
                currentCoroutineContext().ensureActive()
                throw e
            } finally {
                completionHandle?.dispose()
                if (!installed) {
                    runCatching { part.delete() }
                }
            }

            done = targets
                .filter { verifyFile(it.destFile, resolvedSizes[it.destFile] ?: 0L, it.expectedSha256) }
                .sumOf { it.destFile.length() }
            onProgress((done.toFloat() / total).coerceIn(0f, 1f), target.destFile.name)
        }
        onProgress(1f, "Done")
    }

    @OptIn(InternalCoroutinesApi::class)
    private suspend fun cancelCallOnCancellation(call: Call) =
        currentCoroutineContext()[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause != null) call.cancel()
        }

    private suspend fun awaitResponse(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }

    private suspend fun headSize(url: String): Long = try {
        val request = Request.Builder().url(url).head().build()
        val call = HttpClients.download.newCall(request)
        val response = awaitResponse(call)
        response.use { r ->
            r.headers["content-length"]?.toLongOrNull()
                ?: r.body?.contentLength()
                ?: 0L
        }
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        0L
    }

    private fun defaultAvailableBytes(dir: File): Long =
        StatFs(dir.absolutePath).availableBytes
}
