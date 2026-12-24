package com.meetingnotes.app.stt

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Process
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.meetingnotes.app.MeetingNotesApp
import com.meetingnotes.app.audio.WavUtil
import com.meetingnotes.app.util.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder

/**
 * Post-stop speaker diarisation models (separate small download, ~28 MB):
 * pyannote segmentation (int8) + WeSpeaker ResNet34-LM embeddings, both
 * official sherpa-onnx distributions with exact sizes verified 2026-12-22.
 */
class DiarisationModels(context: Context) {
    val dir: File = File(context.filesDir, "models/diarisation")
    val segmentation: File = File(dir, "segmentation.int8.onnx")
    val embedding: File = File(dir, "embedding.onnx")
    private val files = listOf(segmentation, embedding)

    fun isReady(): Boolean =
        ModelDownloader.verifyFile(segmentation, SEGMENTATION_SIZE, SEGMENTATION_SHA256) &&
            ModelDownloader.verifyFile(embedding, EMBEDDING_SIZE, EMBEDDING_SHA256)

    fun isCorrupt(): Boolean = files.any { it.exists() } && !isReady()

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    suspend fun download(onProgress: (Float, String) -> Unit) {
        ModelDownloader.downloadAll(
            dir = dir,
            targets = listOf(
                DownloadTarget(SEGMENTATION_URL, segmentation, SEGMENTATION_SIZE, SEGMENTATION_SHA256),
                DownloadTarget(EMBEDDING_URL, embedding, EMBEDDING_SIZE, EMBEDDING_SHA256),
            ),
            storageLabel = "speaker identification",
            onProgress = onProgress,
        )
    }

    private companion object {
        const val SEGMENTATION_SIZE = 1_540_506L
        const val EMBEDDING_SIZE = 26_530_589L
        const val SEGMENTATION_SHA256 = "d582f4b4c6b48205de7e0643c57df0df5615a3c176189be3fc461e9d18827b5d"
        const val EMBEDDING_SHA256 = "ce2c5db3fb2c438f1d58de35577c951bc27ea0d41ef74968de4a480a1a59e39b"
        const val SEGMENTATION_URL =
            "https://huggingface.co/csukuangfj/sherpa-onnx-pyannote-segmentation-3-0/resolve/main/model.int8.onnx"
        const val EMBEDDING_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/wespeaker_en_voxceleb_resnet34_LM.onnx"
    }
}

/**
 * Runs diarisation over a meeting's WAV or M4A audio and labels each transcript
 * segment with its dominant speaker ("Speaker 1", "Speaker 2", …).
 * Capped at 30 minutes to bound memory/time.
 */
object DiarisationRunner {
    private const val TARGET_SAMPLE_RATE = 16_000
    internal const val MAX_DURATION_MS = 30 * 60 * 1000L
    private const val MAX_SAMPLES_16K = (TARGET_SAMPLE_RATE * (MAX_DURATION_MS / 1000L)).toInt()

    suspend fun run(app: MeetingNotesApp, meetingId: Long): Result<Int> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val dao = app.database.meetingDao()
            val meeting = dao.getById(meetingId) ?: error("Meeting not found")
            val path = meeting.audioPath ?: error("No audio stored for this meeting")
            val models = app.diarisationModels
            check(models.isReady()) { "Speaker-identification models are not downloaded" }
            val file = File(path)
            require(file.exists()) { "Audio file missing" }

            val samples = when {
                path.endsWith(".wav", ignoreCase = true) -> readWavSamples(file)
                path.endsWith(".m4a", ignoreCase = true) || path.endsWith(".mp4", ignoreCase = true) ->
                    decodeAudioTo16kMono(file)
                else -> error("Unsupported audio format for speaker identification")
            }
            require(samples.isNotEmpty()) { "Audio file contains no samples" }

            // Speaker identification is optional background work: keep it from
            // competing with an active mic/decode path on another recording.
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST) }
            val threads = 1
            val config = OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(
                        model = models.segmentation.absolutePath,
                    ),
                    numThreads = threads,
                    provider = "cpu",
                ),
                embedding = SpeakerEmbeddingExtractorConfig(
                    model = models.embedding.absolutePath,
                    numThreads = threads,
                    provider = "cpu",
                ),
            )
            val diarizer = OfflineSpeakerDiarization(null, config)
            val diarSegments = try {
                diarizer.process(samples)
            } finally {
                runCatching { diarizer.release() }
            }

            val updates = linkedMapOf<Long, String>()
            for (segment in dao.getSegments(meetingId)) {
                var bestSpeaker = -1
                var bestOverlapMs = 0L
                for (diar in diarSegments) {
                    val overlap = minOf(segment.endMs, (diar.end * 1000).toLong()) -
                        maxOf(segment.startMs, (diar.start * 1000).toLong())
                    if (overlap > bestOverlapMs) {
                        bestOverlapMs = overlap
                        bestSpeaker = diar.speaker
                    }
                }
                if (bestSpeaker >= 0 && bestOverlapMs > 0) {
                    updates[segment.id] = "Speaker ${bestSpeaker + 1}"
                }
            }
            if (updates.isNotEmpty()) {
                dao.updateSegmentSpeakers(updates)
            }
            updates.size
        }
    }

    internal fun readWavSamples(file: File): FloatArray {
        val (dataOffset, dataSize) = WavUtil.readWavDataRangeIfValid(file)
            ?: throw IllegalArgumentException("Malformed or unsupported WAV file (expected 16 kHz mono 16-bit PCM)")
        val durationMs = WavUtil.wavDurationMs(dataSize)
        require(durationMs <= MAX_DURATION_MS) {
            "Recording is longer than 30 minutes — speaker identification skipped in this version"
        }
        val sampleCountLong = dataSize / 2L
        require(sampleCountLong in 1L..MAX_SAMPLES_16K.toLong()) {
            "WAV audio size out of supported bounds"
        }
        val sampleCount = sampleCountLong.toInt()
        val out = FloatArray(sampleCount)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(dataOffset)
            val buf = ByteArray(64 * 1024)
            var remaining = dataSize
            var sampleIdx = 0
            while (remaining > 0 && sampleIdx < sampleCount) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = raf.read(buf, 0, toRead)
                if (n <= 0) break
                remaining -= n
                var i = 0
                while (i + 1 < n && sampleIdx < sampleCount) {
                    val lo = buf[i].toInt() and 0xFF
                    val hi = buf[i + 1].toInt()
                    out[sampleIdx++] = ((hi shl 8) or lo) / 32768f
                    i += 2
                }
            }
        }
        return out
    }

    /**
     * Decodes an M4A/MP4 audio track to 16 kHz mono float PCM, validating duration,
     * sample rate, and channel count BEFORE allocating PCM buffers so large/corrupt
     * files cannot cause an OOM. Audio is resampled incrementally into a single
     * output buffer (no full-length chunk list + mono copy + resampled copy).
     */
    private suspend fun decodeAudioTo16kMono(file: File): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    inputFormat = f
                    break
                }
            }
            require(trackIndex >= 0 && inputFormat != null) { "No audio track in recording" }

            var durationMs: Long? = null
            if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                val durationUs = inputFormat.getLong(MediaFormat.KEY_DURATION)
                if (durationUs >= 0L) {
                    durationMs = durationUs / 1_000L
                    require(durationMs <= MAX_DURATION_MS) {
                        "Recording is longer than 30 minutes — speaker identification skipped in this version"
                    }
                }
            }

            var sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 0
            var channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 0
            require(sampleRate in 8_000..192_000) { "Unsupported audio sample rate: $sampleRate" }
            require(channelCount in 1..8) { "Unsupported audio channel count: $channelCount" }

            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            if (inputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                pcmEncoding = inputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
            }

            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: error("Missing audio MIME")
            extractor.selectTrack(trackIndex)

            val localCodec = MediaCodec.createDecoderByType(mime)
            codec = localCodec
            localCodec.configure(inputFormat, null, null, 0)
            localCodec.start()

            val maxInputSamples = ((sampleRate.toLong() * MAX_DURATION_MS) / 1000L) + sampleRate
            val maxOutputSamples = MAX_SAMPLES_16K + TARGET_SAMPLE_RATE
            val estimatedOut = durationMs?.let { ms ->
                ((ms * TARGET_SAMPLE_RATE) / 1000L).toInt()
                    .coerceIn(1, maxOutputSamples)
            } ?: minOf(16_000 * 60, maxOutputSamples)
            val sink = StreamingResampler(
                srcRate = sampleRate,
                dstRate = TARGET_SAMPLE_RATE,
                maxOutSamples = maxOutputSamples,
                initialCapacity = estimatedOut,
            )
            var totalMonoSamples = 0L
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val deadlineNanos = System.nanoTime() + DECODE_TIMEOUT_NANOS
            var lastProgressNanos = System.nanoTime()

            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                val nowNanos = System.nanoTime()
                if (nowNanos > deadlineNanos) {
                    error("Audio decoding timed out")
                }
                if (nowNanos - lastProgressNanos > DECODE_STALL_NANOS) {
                    error("Audio decoder stalled")
                }
                if (!inputDone) {
                    val inIdx = localCodec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = localCodec.getInputBuffer(inIdx)
                        if (inBuf == null) {
                            localCodec.queueInputBuffer(inIdx, 0, 0, 0, 0)
                        } else {
                            inBuf.clear()
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                localCodec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                localCodec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                                lastProgressNanos = System.nanoTime()
                            }
                        }
                    }
                }

                val outIdx = localCodec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = localCodec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        require(sampleRate in 8_000..192_000) { "Unsupported decoded sample rate: $sampleRate" }
                        require(channelCount in 1..8) { "Unsupported decoded channel count: $channelCount" }
                        sink.updateSourceRate(sampleRate)
                        lastProgressNanos = System.nanoTime()
                    }
                    outIdx >= 0 -> {
                        lastProgressNanos = System.nanoTime()
                        val outBuf = localCodec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val monoChunk = extractMonoFloats(
                                outBuf,
                                info.size,
                                channelCount,
                                pcmEncoding,
                            )
                            if (monoChunk.isNotEmpty()) {
                                totalMonoSamples += monoChunk.size
                                val maxAllowedForRate = maxOf(
                                    maxInputSamples,
                                    ((sampleRate.toLong() * MAX_DURATION_MS) / 1000L) + sampleRate,
                                )
                                require(totalMonoSamples <= maxAllowedForRate) {
                                    "Recording is longer than 30 minutes — speaker identification skipped in this version"
                                }
                                sink.append(monoChunk)
                            }
                        }
                        localCodec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            return sink.finish()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Incremental linear resampler: appends decoded mono chunks into one bounded
     * 16 kHz output buffer, keeping a one-sample carry across chunk boundaries.
     */
    private class StreamingResampler(
        srcRate: Int,
        private val dstRate: Int,
        private val maxOutSamples: Int,
        initialCapacity: Int,
    ) {
        private var srcRate: Int = srcRate
        private var out = FloatArray(initialCapacity.coerceIn(16_000, maxOutSamples))
        private var outLen = 0
        private var tail = FloatArray(0)
        private var pos = 0.0

        fun updateSourceRate(newRate: Int) {
            if (newRate == srcRate) return
            // Format change mid-stream is rare; carry position scales with the new ratio.
            srcRate = newRate
        }

        fun append(mono: FloatArray) {
            if (mono.isEmpty()) return
            if (srcRate == dstRate) {
                ensureCapacity(mono.size)
                mono.copyInto(out, outLen)
                outLen += mono.size
                return
            }
            val input = if (tail.isEmpty()) mono else FloatArray(tail.size + mono.size).also {
                tail.copyInto(it, 0)
                mono.copyInto(it, tail.size)
            }
            val ratio = srcRate.toDouble() / dstRate.toDouble()
            var localPos = pos
            while (true) {
                val i0 = localPos.toInt()
                val i1 = i0 + 1
                if (i1 >= input.size) break
                val f = (localPos - i0).toFloat()
                ensureCapacity(1)
                out[outLen++] = input[i0] * (1f - f) + input[i1] * f
                localPos += ratio
            }
            val consumed = localPos.toInt().coerceAtMost(input.size)
            tail = if (consumed < input.size) input.copyOfRange(consumed, input.size) else FloatArray(0)
            pos = localPos - consumed
        }

        private fun ensureCapacity(additional: Int) {
            val needed = outLen + additional
            if (needed > maxOutSamples) {
                throw IllegalStateException(
                    "Recording is longer than 30 minutes — speaker identification skipped in this version"
                )
            }
            if (needed <= out.size) return
            var newSize = out.size
            while (newSize < needed) {
                newSize = minOf(maxOutSamples, maxOf(newSize + 1, (newSize * 5L / 4L).toInt()))
            }
            out = out.copyOf(newSize)
        }

        fun finish(): FloatArray {
            if (outLen == 0) return FloatArray(0)
            return if (outLen == out.size) out else out.copyOf(outLen)
        }
    }

    private fun extractMonoFloats(
        buf: java.nio.ByteBuffer,
        byteSize: Int,
        channels: Int,
        pcmEncoding: Int,
    ): FloatArray {
        val dup = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        return when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floatCount = byteSize / 4
                val frameCount = floatCount / channels
                if (frameCount <= 0) return FloatArray(0)
                val out = FloatArray(frameCount)
                val fb = dup.asFloatBuffer()
                for (i in 0 until frameCount) {
                    var sum = 0f
                    for (ch in 0 until channels) {
                        sum += fb.get()
                    }
                    out[i] = (sum / channels).coerceIn(-1f, 1f)
                }
                out
            }
            else -> {
                val shortCount = byteSize / 2
                val frameCount = shortCount / channels
                if (frameCount <= 0) return FloatArray(0)
                val out = FloatArray(frameCount)
                val sb = dup.asShortBuffer()
                for (i in 0 until frameCount) {
                    var sum = 0f
                    for (ch in 0 until channels) {
                        sum += sb.get() / 32768f
                    }
                    out[i] = (sum / channels).coerceIn(-1f, 1f)
                }
                out
            }
        }
    }

    internal fun resampleLinear(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (input.isEmpty() || srcRate == dstRate) return input
        val outLen = ((input.size.toLong() * dstRate) / srcRate).toInt().coerceAtLeast(1)
        require(outLen <= MAX_SAMPLES_16K + TARGET_SAMPLE_RATE) {
            "Recording is longer than 30 minutes — speaker identification skipped in this version"
        }
        val out = FloatArray(outLen)
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, input.lastIndex)
            val idx1 = (idx0 + 1).coerceAtMost(input.lastIndex)
            val frac = (srcPos - idx0).toFloat()
            out[i] = input[idx0] * (1f - frac) + input[idx1] * frac
        }
        return out
    }

    private const val DECODE_TIMEOUT_NANOS = 180_000_000_000L
    private const val DECODE_STALL_NANOS = 15_000_000_000L
}
