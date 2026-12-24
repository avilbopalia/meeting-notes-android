package com.meetingnotes.app.stt

import android.content.Context
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentification
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationConfig
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationWhisperConfig
import java.io.File

/**
 * Optional on-device spoken-language detector (Whisper tiny int8, ~103 MB).
 * Used by Auto-pick to choose the matching downloaded STT model from the first
 * few seconds of a recording. It never uploads audio.
 */
class LanguageIdModels(context: Context) {
    val dir: File = File(context.filesDir, "models/language-id")
    val encoder: File = File(dir, ENCODER_FILE)
    val decoder: File = File(dir, DECODER_FILE)
    private val files = listOf(encoder, decoder)

    fun isReady(): Boolean =
        ModelDownloader.verifyFile(encoder, ENCODER_SIZE, ENCODER_SHA256) &&
            ModelDownloader.verifyFile(decoder, DECODER_SIZE, DECODER_SHA256)

    fun isCorrupt(): Boolean = files.any { it.exists() } && !isReady()

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    suspend fun download(onProgress: (Float, String) -> Unit) {
        ModelDownloader.downloadAll(
            dir = dir,
            targets = listOf(
                DownloadTarget(
                    url = BASE_URL + ENCODER_FILE,
                    destFile = encoder,
                    expectedSize = ENCODER_SIZE,
                    expectedSha256 = ENCODER_SHA256,
                ),
                DownloadTarget(
                    url = BASE_URL + DECODER_FILE,
                    destFile = decoder,
                    expectedSize = DECODER_SIZE,
                    expectedSha256 = DECODER_SHA256,
                ),
            ),
            storageLabel = "language detector",
            onProgress = onProgress,
        )
    }

    /**
     * Returns an ISO language code such as "en", "hi" or "gu", or null when the
     * detector is unavailable or inference fails. Blocking; call off the main thread.
     */
    fun detect(samples: FloatArray): String? {
        if (!isReady() || samples.isEmpty()) return null
        val slid = runCatching {
            SpokenLanguageIdentification(
                config = SpokenLanguageIdentificationConfig(
                    whisper = SpokenLanguageIdentificationWhisperConfig(
                        encoder = encoder.absolutePath,
                        decoder = decoder.absolutePath,
                    ),
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
                    debug = false,
                    provider = "cpu",
                )
            )
        }.getOrNull() ?: return null
        return try {
            val stream = slid.createStream()
            try {
                stream.acceptWaveform(samples, 16_000)
                slid.compute(stream).trim().lowercase().substringBefore('-').takeIf { it.isNotEmpty() }
            } finally {
                runCatching { stream.release() }
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { slid.release() }
        }
    }

    internal companion object {
        const val BASE_URL =
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/main/"
        const val ENCODER_FILE = "tiny-encoder.int8.onnx"
        const val DECODER_FILE = "tiny-decoder.int8.onnx"
        const val ENCODER_SIZE = 12_937_772L
        const val DECODER_SIZE = 89_855_401L
        const val ENCODER_SHA256 =
            "d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434"
        const val DECODER_SHA256 =
            "d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925"
    }
}
