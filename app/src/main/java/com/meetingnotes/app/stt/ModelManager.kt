package com.meetingnotes.app.stt

import android.content.Context
import java.io.File

enum class SttModelKind { STREAMING_TRANSDUCER, OFFLINE_TRANSDUCER, OFFLINE_CTC }

/** Selectable offline STT models (Settings → Speech recognition). */
enum class SttModel(
    val dirName: String,
    val label: String,
    val sizeLabel: String,
    val baseUrl: String,
    val kind: SttModelKind,
    val tokensUrl: String = "",
    val encoderFile: String = "",
    val decoderFile: String = "",
    val joinerFile: String = "",
    val singleModelFile: String = "",
    val tokensFile: String = "tokens.txt",
) {
    ZIPFORMER(
        dirName = "zipformer-en-20M",
        label = "Zipformer EN 20M",
        sizeLabel = "~66 MB · fast streaming",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17/resolve/main/",
        kind = SttModelKind.STREAMING_TRANSDUCER,
        encoderFile = "encoder-epoch-99-avg-1.int8.onnx",
        decoderFile = "decoder-epoch-99-avg-1.int8.onnx",
        joinerFile = "joiner-epoch-99-avg-1.int8.onnx",
    ),
    PARAKEET(
        dirName = "parakeet-tdt-0.6b-v2-int8",
        label = "Parakeet TDT 0.6B",
        sizeLabel = "~661 MB · best accuracy (heavier)",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/",
        kind = SttModelKind.OFFLINE_TRANSDUCER,
        encoderFile = "encoder.int8.onnx",
        decoderFile = "decoder.int8.onnx",
        joinerFile = "joiner.int8.onnx",
    ),
    HINDI(
        dirName = "indicconformer-hi-int8",
        label = "IndicConformer Hindi",
        sizeLabel = "~198 MB · Hindi",
        baseUrl = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/main/hi/",
        tokensUrl = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/main/tokens.txt",
        kind = SttModelKind.OFFLINE_CTC,
        singleModelFile = "model.int8.onnx",
    ),
    GUJARATI(
        dirName = "indicconformer-gu-int8",
        label = "IndicConformer Gujarati",
        sizeLabel = "~198 MB · Gujarati",
        baseUrl = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/main/gu/",
        tokensUrl = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/main/tokens.txt",
        kind = SttModelKind.OFFLINE_CTC,
        singleModelFile = "model.int8.onnx",
    ),
    MULTI(
        dirName = "zipformer-multi-8lang-2025-02-10",
        label = "Zipformer Multi-lingual",
        sizeLabel = "~339 MB · AR/EN/ID/JA/RU/TH/VI/ZH",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10/resolve/main/",
        kind = SttModelKind.STREAMING_TRANSDUCER,
        encoderFile = "encoder-epoch-75-avg-11-chunk-16-left-128.int8.onnx",
        // Upstream ships only the fp32 decoder for this model (no .int8.onnx).
        decoderFile = "decoder-epoch-75-avg-11-chunk-16-left-128.onnx",
        joinerFile = "joiner-epoch-75-avg-11-chunk-16-left-128.int8.onnx",
    );

    val fileNames: List<String>
        get() = buildList {
            if (encoderFile.isNotEmpty()) add(encoderFile)
            if (decoderFile.isNotEmpty()) add(decoderFile)
            if (joinerFile.isNotEmpty()) add(joinerFile)
            if (singleModelFile.isNotEmpty()) add(singleModelFile)
            add(tokensFile)
        }
}

/** Absolute file paths for one model's files. */
data class ModelFiles(
    val model: SttModel,
    val dir: File,
    val tokens: File,
    val encoder: File? = null,
    val decoder: File? = null,
    val joiner: File? = null,
    val singleModel: File? = null,
) {
    val all: List<File> get() = listOfNotNull(encoder, decoder, joiner, singleModel, tokens)
}

/**
 * Offline STT model downloads.
 *
 * Exact upstream sizes and SHA-256 digests (Hugging Face API, verified
 * 2026-12-22 / 2026-12-24) so truncated, corrupt or tampered downloads are
 * rejected instead of trusted by size alone. Downloads delegate to
 * [ModelDownloader] (streaming `.part`, storage pre-check, cancellation cleanup).
 */
class ModelManager(private val context: Context) {
    private val rootDir: File = File(context.filesDir, "models")

    /** Zipformer files (back-compat accessors). */
    val encoder: File get() = requireNotNull(filesFor(SttModel.ZIPFORMER).encoder)
    val decoder: File get() = requireNotNull(filesFor(SttModel.ZIPFORMER).decoder)
    val joiner: File get() = requireNotNull(filesFor(SttModel.ZIPFORMER).joiner)
    val tokens: File get() = filesFor(SttModel.ZIPFORMER).tokens

    fun filesFor(model: SttModel): ModelFiles {
        val dir = File(rootDir, model.dirName)
        fun file(name: String): File? = name.takeIf { it.isNotEmpty() }?.let { File(dir, it) }
        return ModelFiles(
            model = model,
            dir = dir,
            tokens = File(dir, model.tokensFile),
            encoder = file(model.encoderFile),
            decoder = file(model.decoderFile),
            joiner = file(model.joinerFile),
            singleModel = file(model.singleModelFile),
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
            val url = if (file.name == model.tokensFile && model.tokensUrl.isNotEmpty()) {
                model.tokensUrl
            } else {
                model.baseUrl + file.name
            }
            DownloadTarget(
                url = url,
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
        /** Exact upstream sizes (HF resolve content-length, verified 2026-12-22 / 2026-12-24). */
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
            SttModel.HINDI to mapOf(
                "model.int8.onnx" to 197_595_593L,
                "tokens.txt" to 67_605L,
            ),
            SttModel.GUJARATI to mapOf(
                "model.int8.onnx" to 197_595_461L,
                "tokens.txt" to 67_605L,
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
                "encoder.int8.onnx" to "928beda4b0aeebed5f577a60d7047a798228073fc3d32782ed3e7526f5760353",
                "decoder.int8.onnx" to "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41",
                "joiner.int8.onnx" to "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428",
                "tokens.txt" to "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d",
            ),
            SttModel.HINDI to mapOf(
                "model.int8.onnx" to "915c71e04dd7e5378a4057fdebb252b3a587188e4e99db6d7ce0909ad5ad05fa",
                "tokens.txt" to "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2",
            ),
            SttModel.GUJARATI to mapOf(
                "model.int8.onnx" to "822ed7f0b809bbd479275bf91c913d05564b88c0d082bbcba2f37999b88cb598",
                "tokens.txt" to "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2",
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
