package com.meetingnotes.app.stt

import android.content.Context
import java.io.File

/** Selectable offline STT models (Settings → Speech recognition). */
enum class SttModel(
    val dirName: String,
    val label: String,
    val sizeLabel: String,
    val baseUrl: String,
    val encoderFile: String,
    val decoderFile: String,
    val joinerFile: String,
    val tokensFile: String = "tokens.txt",
) {
    ZIPFORMER(
        dirName = "zipformer-en-20M",
        label = "Zipformer EN 20M",
        sizeLabel = "~66 MB · fast streaming",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17/resolve/main/",
        encoderFile = "encoder-epoch-99-avg-1.int8.onnx",
        decoderFile = "decoder-epoch-99-avg-1.int8.onnx",
        joinerFile = "joiner-epoch-99-avg-1.int8.onnx",
    ),
    PARAKEET(
        dirName = "parakeet-tdt-0.6b-v2-int8",
        label = "Parakeet TDT 0.6B",
        sizeLabel = "~661 MB · best accuracy (heavier)",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/",
        encoderFile = "encoder.int8.onnx",
        decoderFile = "decoder.int8.onnx",
        joinerFile = "joiner.int8.onnx",
    ),
    KOREAN(
        dirName = "zipformer-korean-2024-06-16",
        label = "Zipformer Korean",
        sizeLabel = "~132 MB · Korean",
        baseUrl = "https://huggingface.co/k2-fsa/sherpa-onnx-streaming-zipformer-korean-2024-06-16/resolve/main/",
        encoderFile = "encoder-epoch-99-avg-1.int8.onnx",
        decoderFile = "decoder-epoch-99-avg-1.int8.onnx",
        joinerFile = "joiner-epoch-99-avg-1.int8.onnx",
    ),
    MULTI(
        dirName = "zipformer-multi-8lang-2025-02-10",
        label = "Zipformer Multi-lingual",
        sizeLabel = "~339 MB · AR/EN/ID/JA/RU/TH/VI/ZH",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10/resolve/main/",
        encoderFile = "encoder-epoch-75-avg-11-chunk-16-left-128.int8.onnx",
        // Upstream ships only the fp32 decoder for this model (no .int8.onnx).
        decoderFile = "decoder-epoch-75-avg-11-chunk-16-left-128.onnx",
        joinerFile = "joiner-epoch-75-avg-11-chunk-16-left-128.int8.onnx",
    ),
}

/** Absolute file paths for one model's four files. */
data class ModelFiles(
    val model: SttModel,
    val dir: File,
    val encoder: File,
    val decoder: File,
    val joiner: File,
    val tokens: File,
) {
    val all: List<File> get() = listOf(encoder, decoder, joiner, tokens)
}

/**
 * Offline STT model downloads.
 *
 * Four sherpa-onnx models, each with exact upstream sizes and SHA-256 digests
 * (Hugging Face API, verified 2026-12-22) so truncated, corrupt or tampered
 * downloads are rejected instead of trusted by size alone. Downloads delegate
 * to [ModelDownloader] (streaming `.part`, storage pre-check, cancellation cleanup).
 */
class ModelManager(private val context: Context) {
    private val rootDir: File = File(context.filesDir, "models")

    /** Zipformer files (back-compat accessors). */
    val encoder: File get() = filesFor(SttModel.ZIPFORMER).encoder
    val decoder: File get() = filesFor(SttModel.ZIPFORMER).decoder
    val joiner: File get() = filesFor(SttModel.ZIPFORMER).joiner
    val tokens: File get() = filesFor(SttModel.ZIPFORMER).tokens

    fun filesFor(model: SttModel): ModelFiles {
        val dir = File(rootDir, model.dirName)
        return ModelFiles(
            model, dir,
            encoder = File(dir, model.encoderFile),
            decoder = File(dir, model.decoderFile),
            joiner = File(dir, model.joinerFile),
            tokens = File(dir, model.tokensFile),
        )
    }

    fun expectedSize(model: SttModel, file: File): Long =
        EXPECTED_SIZES[model]?.get(file.name) ?: 0L

    fun expectedSha256(model: SttModel, file: File): String =
        EXPECTED_SHA256[model]?.get(file.name) ?: ""

    fun totalExpectedSize(model: SttModel): Long =
        EXPECTED_SIZES[model]?.values?.sum() ?: 0L

    fun isDownloaded(model: SttModel = SttModel.ZIPFORMER): Boolean =
        filesFor(model).all.all {
            ModelDownloader.verifyFile(it, expectedSize(model, it), expectedSha256(model, it))
        }

    /** True when some files of the model are present but at least one is missing/corrupt. */
    fun isCorrupt(model: SttModel): Boolean =
        filesFor(model).all.any { it.exists() } && !isDownloaded(model)

    /** Deletes all files of one model (repair path: wipe, then download fresh). */
    fun deleteAll(model: SttModel) {
        filesFor(model).dir.listFiles()?.forEach { it.delete() }
    }

    /**
     * Downloads [model] (skipping verified files). [onProgress] gets
     * (0..1 overall, current file name). Throws on insufficient storage,
     * HTTP failure, cancellation, size/checksum mismatch, or incomplete download.
     */
    suspend fun download(model: SttModel, onProgress: (Float, String) -> Unit) {
        val files = filesFor(model)
        val targets = files.all.map { file ->
            DownloadTarget(
                url = model.baseUrl + file.name,
                destFile = file,
                expectedSize = expectedSize(model, file),
                expectedSha256 = expectedSha256(model, file),
            )
        }
        ModelDownloader.downloadAll(
            dir = files.dir,
            targets = targets,
            storageLabel = model.label,
            onProgress = onProgress,
        )
    }

    internal companion object {
        /** Exact upstream sizes (HF resolve content-length, verified 2026-12-22). */
        val EXPECTED_SIZES: Map<SttModel, Map<String, Long>> = mapOf(
            SttModel.ZIPFORMER to mapOf(
                "encoder-epoch-99-avg-1.int8.onnx" to 42_845_182L,
                "decoder-epoch-99-avg-1.int8.onnx" to 539_499L,
                "joiner-epoch-99-avg-1.int8.onnx" to 259_572L,
                "tokens.txt" to 5_048L,
            ),
            SttModel.PARAKEET to mapOf(
                "encoder.int8.onnx" to 652_282_309L,
                "decoder.int8.onnx" to 7_257_753L,
                "joiner.int8.onnx" to 1_739_080L,
                "tokens.txt" to 9_384L,
            ),
            SttModel.KOREAN to mapOf(
                "encoder-epoch-99-avg-1.int8.onnx" to 126_968_852L,
                "decoder-epoch-99-avg-1.int8.onnx" to 2_844_692L,
                "joiner-epoch-99-avg-1.int8.onnx" to 2_581_421L,
                "tokens.txt" to 60_246L,
            ),
            SttModel.MULTI to mapOf(
                "encoder-epoch-75-avg-11-chunk-16-left-128.int8.onnx" to 296_583_597L,
                "decoder-epoch-75-avg-11-chunk-16-left-128.onnx" to 33_837_085L,
                "joiner-epoch-75-avg-11-chunk-16-left-128.int8.onnx" to 8_257_421L,
                "tokens.txt" to 195_244L,
            ),
        )

        /** Pinned SHA-256 digests for every model file (HF LFS oid / computed for tokens.txt). */
        val EXPECTED_SHA256: Map<SttModel, Map<String, String>> = mapOf(
            SttModel.ZIPFORMER to mapOf(
                "encoder-epoch-99-avg-1.int8.onnx" to "3810755ce7c3ab26b42a8bcf39d191308fa27fb0f53358823ba46141d03b7eb3",
                "decoder-epoch-99-avg-1.int8.onnx" to "21e2a2acd961b3ac72f55be2f10f1a285e1b0b0ba010d7c0b6eab141411b163c",
                "joiner-epoch-99-avg-1.int8.onnx" to "e085d73b593cf9b0707f370dbd656d58327d3fe36d80d849202ef81df02cb01e",
                "tokens.txt" to "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb",
            ),
            SttModel.PARAKEET to mapOf(
                "encoder.int8.onnx" to "92a10bd9c23936ea0566c29f963bc57c2a5df4261b6a8921c39abea66557ca8b",
                "decoder.int8.onnx" to "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41",
                "joiner.int8.onnx" to "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428",
                "tokens.txt" to "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d",
            ),
            SttModel.KOREAN to mapOf(
                "encoder-epoch-99-avg-1.int8.onnx" to "8d0b1aa24fbedd4e3948564ab7facd151b8ce9b0c48fc987c541de2de3af5697",
                "decoder-epoch-99-avg-1.int8.onnx" to "68ea197936aabd249f38b53a87c775422bca64428ad4427d0e6e8092593e71fb",
                "joiner-epoch-99-avg-1.int8.onnx" to "128b80a66a1f718488af8560f9d15895109b99ff3e573f0a0130e03774ef1ced",
                "tokens.txt" to "016bdf0965029263b7ad01b742366ee542ef0bef38261510e8176ff6f2e9e668",
            ),
            SttModel.MULTI to mapOf(
                "encoder-epoch-75-avg-11-chunk-16-left-128.int8.onnx" to "f9001ed7a9e46d0294438c1a30cd7c72d1cc4bdd4e7880edbcda36f67081e32e",
                "decoder-epoch-75-avg-11-chunk-16-left-128.onnx" to "7ebc63f34b21c8efb4a41a5a2eee7fe1448829ce0230ecc5369e67fc14d90d48",
                "joiner-epoch-75-avg-11-chunk-16-left-128.int8.onnx" to "db88e3172323551abaa99b91b18fb422a27ea4a834fd0db10389f9478816f917",
                "tokens.txt" to "784f24950f6bcce1b0021035632dd60fd4617ecd8ca0581ab57d7b39d77ba5ab",
            ),
        )
    }
}
