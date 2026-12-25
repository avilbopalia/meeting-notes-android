package com.meetingnotes.app.stt

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

interface SttEngine {
    val label: String

    fun start(
        onPartial: (String) -> Unit,
        onSegment: (text: String, startMs: Long, endMs: Long) -> Unit,
        onError: (String) -> Unit,
    )

    /** Sherpa only: feed 16 kHz mono PCM floats from the audio thread. */
    fun acceptPcm(samples: FloatArray, elapsedMs: Long) {}

    /** Finalize the current utterance as a segment (used on pause). Default: no-op. */
    fun flushSegment() {}

    /** Rebase this engine's internal clock (used after a pause/resume cycle). Default: no-op. */
    fun setElapsedBase(baseMs: Long) {}

    fun stop()
}

/**
 * Offline streaming recognizer (sherpa-onnx Zipformer).
 *
 * PCM handoff is a bounded queue consumed by a dedicated decode thread, so slow
 * JNI decoding never blocks the microphone capture thread (and stop() never
 * waits forever on the audio thread holding the recognizer lock). acceptPcm()
 * drops the oldest queued frame when full rather than blocking capture.
 */
class SherpaSttEngine(private val models: ModelFiles) : SttEngine {
    override val label: String = "Sherpa-onnx ${models.model.label} (offline)"

    private val lock = Any()
    private var recognizer: OnlineRecognizer? = null
    private var stream: OnlineStream? = null
    private var onPartial: ((String) -> Unit)? = null
    private var onSegment: ((String, Long, Long) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null
    private var lastPartial: String = ""
    private var lastPartialEmitMs: Long = 0L
    private var segmentStartMs: Long = 0
    private var lastElapsedMs: Long = 0
    private var lastErrorReportMs: Long = 0

    private data class Frame(val samples: FloatArray, val elapsedMs: Long)

    // Up to 60 s of bounded backlog so a short parallel CPU spike does not
    // permanently drop speech. Decode remains responsible for catching up.
    private val pcmQueue = LinkedBlockingQueue<Frame>(600)
    @Volatile private var running = false
    private var decodeThread: Thread? = null

    override fun start(
        onPartial: (String) -> Unit,
        onSegment: (String, Long, Long) -> Unit,
        onError: (String) -> Unit,
    ) {
        this.onPartial = onPartial
        this.onSegment = onSegment
        this.onError = onError
        try {
            // Lightweight streaming Zipformer models stay real-time on 1-2 threads;
            // fewer ONNX Runtime worker threads cut background/screen-off CPU burn.
            val threads = sherpaStreamingThreadCount(Runtime.getRuntime().availableProcessors())
            val modelConfig = requireNotNull(models.encoder) {
                "Streaming model is missing its encoder file"
            }
            val decoder = requireNotNull(models.decoder) {
                "Streaming model is missing its decoder file"
            }
            val joiner = requireNotNull(models.joiner) {
                "Streaming model is missing its joiner file"
            }
            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = modelConfig.absolutePath,
                        decoder = decoder.absolutePath,
                        joiner = joiner.absolutePath,
                    ),
                    tokens = models.tokens.absolutePath,
                    numThreads = threads,
                    provider = "cpu",
                ),
                endpointConfig = EndpointConfig(
                    rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 2.4f, minUtteranceLength = 0f),
                    rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = 1.2f, minUtteranceLength = 0f),
                    rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0f, minUtteranceLength = 25f),
                ),
                enableEndpoint = true,
                decodingMethod = "greedy_search",
                maxActivePaths = 4,
            )
            val rec = OnlineRecognizer(null, config)
            synchronized(lock) {
                recognizer = rec
                stream = rec.createStream()
            }
        } catch (t: Throwable) {
            onError("Sherpa recognizer failed to start: ${t.message ?: t.javaClass.simpleName}")
            return
        }
        running = true
        decodeThread = Thread({ decodeLoop() }, "sherpa-decode")
            .apply { isDaemon = true; priority = Thread.MAX_PRIORITY - 2; start() }
    }

    private fun reportDecodeError(t: Throwable) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastErrorReportMs >= ERROR_THROTTLE_MS) {
            lastErrorReportMs = now
            onError?.invoke("Speech decode error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun decodeLoop() {
        while (running || pcmQueue.isNotEmpty()) {
            val frame = try {
                pcmQueue.poll(50, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                break
            } ?: continue
            synchronized(lock) {
                val rec = recognizer ?: return
                val streamLocal = stream ?: return
                lastElapsedMs = frame.elapsedMs
                runCatching {
                    streamLocal.acceptWaveform(frame.samples, 16000)
                    if (!running && pcmQueue.size > PARTIAL_BACKLOG_LIMIT) {
                        return@runCatching
                    }
                    while (rec.isReady(streamLocal)) rec.decode(streamLocal)
                    val endpoint = rec.isEndpoint(streamLocal)
                    val emitPartial = running && !endpoint &&
                        pcmQueue.size <= PARTIAL_BACKLOG_LIMIT &&
                        frame.elapsedMs - lastPartialEmitMs >= PARTIAL_INTERVAL_MS
                    // Always finalize endpoint text, but throttle live partials: the
                    // 100 ms audio frames otherwise cause continuous JNI + UI work.
                    if (endpoint || emitPartial) {
                        val text = rec.getResult(streamLocal).text.trim()
                        if (endpoint) {
                            if (text.isNotBlank()) onSegment?.invoke(text, segmentStartMs, frame.elapsedMs)
                            rec.reset(streamLocal)
                            lastPartial = ""
                            segmentStartMs = frame.elapsedMs
                            lastPartialEmitMs = frame.elapsedMs
                            if (running) onPartial?.invoke("")
                        } else {
                            lastPartialEmitMs = frame.elapsedMs
                            if (text != lastPartial) {
                                lastPartial = text
                                onPartial?.invoke(text)
                            }
                        }
                    }
                }.onFailure { reportDecodeError(it) }
            }
        }
    }

    override fun flushSegment() {
        synchronized(lock) {
            val rec = recognizer ?: return
            val streamLocal = stream ?: return
            runCatching {
                while (rec.isReady(streamLocal)) rec.decode(streamLocal)
                val text = rec.getResult(streamLocal).text.trim()
                if (text.isNotBlank()) onSegment?.invoke(text, segmentStartMs, lastElapsedMs)
                rec.reset(streamLocal)
                lastPartial = ""
                segmentStartMs = lastElapsedMs
                onPartial?.invoke("")
            }.onFailure { reportDecodeError(it) }
        }
    }

    override fun acceptPcm(samples: FloatArray, elapsedMs: Long) {
        if (!running) return
        if (!pcmQueue.offer(Frame(samples, elapsedMs))) {
            pcmQueue.poll() // drop oldest frame: capture must never block on decode
            pcmQueue.offer(Frame(samples, elapsedMs))
            droppedFrames++
            reportDropIfDue()
        }
    }

    private var droppedFrames: Int = 0
    private var lastDropReportMs: Long = 0L
    private fun reportDropIfDue() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDropReportMs >= ERROR_THROTTLE_MS) {
            lastDropReportMs = now
            onError?.invoke("Speech decode falling behind — $droppedFrames frames dropped (audio may have gaps)")
        }
    }

    override fun stop() {
        running = false
        val thread = decodeThread
        thread?.join(10_000)
        if (thread?.isAlive == true) {
            thread.interrupt()
            thread.join(1_000)
        }
        decodeThread = null
        synchronized(lock) {
            val rec = recognizer
            val streamLocal = stream
            if (rec != null && streamLocal != null) {
                runCatching {
                    streamLocal.inputFinished()
                    while (rec.isReady(streamLocal)) rec.decode(streamLocal)
                    val text = rec.getResult(streamLocal).text.trim()
                    if (text.isNotBlank()) onSegment?.invoke(text, segmentStartMs, lastElapsedMs)
                }.onFailure { reportDecodeError(it) }
            }
            runCatching { streamLocal?.release() }
            runCatching { rec?.release() }
            stream = null
            recognizer = null
        }
        pcmQueue.clear()
    }

    private companion object {
        const val PARTIAL_BACKLOG_LIMIT = 40
        const val PARTIAL_INTERVAL_MS = 300L
        const val ERROR_THROTTLE_MS = 10_000L
    }
}

internal fun sherpaStreamingThreadCount(availableProcessors: Int): Int =
    availableProcessors.coerceIn(1, 2)

/**
 * Shared offline (non-streaming) VAD-segmented engine: PCM frames queue to a
 * decode thread; an energy VAD cuts segments at ~1.2 s of trailing silence
 * (or 15 s max), each segment is decoded in one shot via OfflineRecognizer.
 * Partials re-decode the in-progress segment every ~4 s when running and queue
 * backlog is healthy. The capture thread never blocks (queue drops oldest
 * frames when full).
 */
private class OfflineSegmentSttEngine(
    override val label: String,
    private val recognizerName: String,
    private val recognizerFactory: (Int) -> OfflineRecognizer,
) : SttEngine {
    private val lock = Any()
    private var recognizer: OfflineRecognizer? = null
    private var onPartial: ((String) -> Unit)? = null
    private var onSegment: ((String, Long, Long) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null

    private data class Frame(val samples: FloatArray, val elapsedMs: Long)

    // Up to 60 s of bounded backlog so a short parallel CPU spike does not
    // permanently drop speech. Decode remains responsible for catching up.
    private val pcmQueue = LinkedBlockingQueue<Frame>(600)
    @Volatile private var running = false
    private var decodeThread: Thread? = null

    // Current segment audio (grown on demand; capped by the 15 s endpoint).
    private var segBuf = FloatArray(16_000 * 20)
    private var segLen = 0
    private var segmentStartMs: Long = 0
    private var lastElapsedMs: Long = 0
    private var silenceRunMs: Long = 0
    private var lastPartialText: String = ""
    private var lastPartialAtMs: Long = 0
    private var lastErrorReportMs: Long = 0

    override fun start(
        onPartial: (String) -> Unit,
        onSegment: (String, Long, Long) -> Unit,
        onError: (String) -> Unit,
    ) {
        this.onPartial = onPartial
        this.onSegment = onSegment
        this.onError = onError
        try {
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val rec = recognizerFactory(threads)
            synchronized(lock) { recognizer = rec }
        } catch (t: Throwable) {
            onError("$recognizerName recognizer failed to start: ${t.message ?: t.javaClass.simpleName}")
            return
        }
        running = true
        decodeThread = Thread({ decodeLoop() }, "${recognizerName.lowercase(Locale.US)}-decode")
            .apply { isDaemon = true; priority = Thread.MAX_PRIORITY - 2; start() }
    }

    override fun acceptPcm(samples: FloatArray, elapsedMs: Long) {
        if (!running) return
        if (!pcmQueue.offer(Frame(samples, elapsedMs))) {
            pcmQueue.poll() // drop oldest: capture must never block on decode
            pcmQueue.offer(Frame(samples, elapsedMs))
            droppedFrames++
            reportDropIfDue()
        }
    }

    private var droppedFrames: Int = 0
    private var lastDropReportMs: Long = 0L
    private fun reportDropIfDue() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDropReportMs >= ERROR_THROTTLE_MS) {
            lastDropReportMs = now
            onError?.invoke("Speech decode falling behind — $droppedFrames frames dropped (audio may have gaps)")
        }
    }

    override fun flushSegment() {
        synchronized(lock) {
            if (segLen > 0) finishSegmentLocked(lastElapsedMs)
        }
    }

    override fun stop() {
        running = false
        val thread = decodeThread
        thread?.join(10_000)
        if (thread?.isAlive == true) {
            thread.interrupt()
            thread.join(1_000)
        }
        decodeThread = null
        synchronized(lock) {
            runCatching { if (segLen > 0) finishSegmentLocked(lastElapsedMs) }
                .onFailure { reportDecodeError(it) }
            runCatching { recognizer?.release() }
            recognizer = null
        }
        pcmQueue.clear()
        segLen = 0
    }

    private fun reportDecodeError(t: Throwable) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastErrorReportMs >= ERROR_THROTTLE_MS) {
            lastErrorReportMs = now
            onError?.invoke("Speech decode error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun decodeLoop() {
        while (running || pcmQueue.isNotEmpty()) {
            val frame = try {
                pcmQueue.poll(50, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                break
            } ?: continue
            synchronized(lock) {
                if (recognizer == null) return
                lastElapsedMs = frame.elapsedMs
                appendSamples(frame.samples)
                val frameMs = (frame.samples.size / 16).toLong().coerceAtLeast(1)
                val rms = frameEnergy(frame.samples)
                if (rms > 0.01f) silenceRunMs = 0 else silenceRunMs += frameMs
                val segMs = segLen / 16L
                when {
                    segLen > 0 && silenceRunMs >= 1_200 -> finishSegmentLocked(frame.elapsedMs)
                    // Keep offline chunks bounded: long one-shot NeMo/Indic clips
                    // degrade accuracy and repeatedly re-decoding them for partials
                    // gets progressively slower on long meetings.
                    segMs >= MAX_SEGMENT_MS -> finishSegmentLocked(frame.elapsedMs)
                    running && pcmQueue.size <= PARTIAL_BACKLOG_LIMIT &&
                        segMs >= 1_500 && frame.elapsedMs - lastPartialAtMs >= PARTIAL_INTERVAL_MS ->
                        decodePartialLocked(frame.elapsedMs)
                }
            }
        }
    }

    private fun appendSamples(samples: FloatArray) {
        if (segLen == 0) segmentStartMs = lastElapsedMs
        if (segLen + samples.size > segBuf.size) {
            segBuf = segBuf.copyOf(maxOf(segBuf.size * 2, segLen + samples.size))
        }
        samples.copyInto(segBuf, segLen)
        segLen += samples.size
    }

    private fun frameEnergy(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (v in samples) sum += v.toDouble() * v
        return kotlin.math.sqrt(sum / samples.size).toFloat()
    }

    private fun decodeAudioLocked(audio: FloatArray): String {
        val rec = recognizer ?: return ""
        val stream = rec.createStream()
        return try {
            stream.acceptWaveform(audio, 16000)
            rec.decode(stream)
            rec.getResult(stream).text.trim()
        } finally {
            runCatching { stream.release() }
        }
    }

    private fun decodePartialLocked(nowMs: Long) {
        lastPartialAtMs = nowMs
        val text = runCatching { decodeAudioLocked(segBuf.copyOf(segLen)) }
            .onFailure { reportDecodeError(it) }
            .getOrDefault("")
        if (text.isNotBlank() && text != lastPartialText) {
            lastPartialText = text
            onPartial?.invoke(text)
        }
    }

    private fun finishSegmentLocked(endMs: Long) {
        if (segLen == 0) return
        val audio = segBuf.copyOf(segLen)
        val start = segmentStartMs
        segLen = 0
        silenceRunMs = 0
        lastPartialText = ""
        val text = runCatching { decodeAudioLocked(audio) }
            .onFailure { reportDecodeError(it) }
            .getOrDefault("")
        if (text.isNotBlank()) onSegment?.invoke(text, start, endMs)
        segmentStartMs = endMs
        onPartial?.invoke("")
    }

    private companion object {
        const val PARTIAL_BACKLOG_LIMIT = 40
        const val PARTIAL_INTERVAL_MS = 4_000L
        const val MAX_SEGMENT_MS = 15_000L
        const val ERROR_THROTTLE_MS = 10_000L
    }
}

internal const val PARAKEET_MODEL_TYPE = "nemo_transducer"

/** Offline NeMo Parakeet-TDT recognizer (English, highest accuracy, heavier). */
class ParakeetSttEngine(files: ModelFiles) : SttEngine {
    private val impl = OfflineSegmentSttEngine(
        label = "Sherpa-onnx Parakeet (offline)",
        recognizerName = "Parakeet",
        recognizerFactory = { threads ->
            val encoder = requireNotNull(files.encoder) { "Parakeet is missing its encoder" }
            val decoder = requireNotNull(files.decoder) { "Parakeet is missing its decoder" }
            val joiner = requireNotNull(files.joiner) { "Parakeet is missing its joiner" }
            OfflineRecognizer(
                null,
                OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        transducer = OfflineTransducerModelConfig(
                            encoder = encoder.absolutePath,
                            decoder = decoder.absolutePath,
                            joiner = joiner.absolutePath,
                        ),
                        tokens = files.tokens.absolutePath,
                        numThreads = threads,
                        provider = "cpu",
                        // NVIDIA NeMo Parakeet-TDT must use the NeMo transducer
                        // implementation; plain "transducer" fails to read its
                        // decoder metadata (vocab_size).
                        modelType = PARAKEET_MODEL_TYPE,
                    ),
                    decodingMethod = "greedy_search",
                    maxActivePaths = 4,
                ),
            )
        },
    )
    override val label: String get() = impl.label
    override fun start(
        onPartial: (String) -> Unit,
        onSegment: (String, Long, Long) -> Unit,
        onError: (String) -> Unit,
    ) = impl.start(onPartial, onSegment, onError)
    override fun acceptPcm(samples: FloatArray, elapsedMs: Long) = impl.acceptPcm(samples, elapsedMs)
    override fun flushSegment() = impl.flushSegment()
    override fun setElapsedBase(baseMs: Long) = impl.setElapsedBase(baseMs)
    override fun stop() = impl.stop()
}

/**
 * AI4Bharat IndicConformer offline NeMo-CTC recognizer for Hindi or Gujarati.
 * Each language has its own quantized model with the vocabulary mask baked in,
 * so the output script stays in the selected language. Uses VAD-segmented
 * decoding through the shared offline engine.
 */
class IndicConformerSttEngine(files: ModelFiles) : SttEngine {
    private val impl = OfflineSegmentSttEngine(
        label = "Sherpa-onnx ${files.model.label} (offline)",
        recognizerName = "IndicConformer",
        recognizerFactory = { threads ->
            val model = requireNotNull(files.singleModel) {
                "IndicConformer is missing its model file"
            }
            OfflineRecognizer(
                null,
                OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        nemo = OfflineNemoEncDecCtcModelConfig(model = model.absolutePath),
                        tokens = files.tokens.absolutePath,
                        numThreads = threads,
                        provider = "cpu",
                    ),
                    decodingMethod = "greedy_search",
                    maxActivePaths = 4,
                ),
            )
        },
    )
    override val label: String get() = impl.label
    override fun start(
        onPartial: (String) -> Unit,
        onSegment: (String, Long, Long) -> Unit,
        onError: (String) -> Unit,
    ) = impl.start(onPartial, onSegment, onError)
    override fun acceptPcm(samples: FloatArray, elapsedMs: Long) = impl.acceptPcm(samples, elapsedMs)
    override fun flushSegment() = impl.flushSegment()
    override fun setElapsedBase(baseMs: Long) = impl.setElapsedBase(baseMs)
    override fun stop() = impl.stop()
}

/**
 * Fallback: Android's own SpeechRecognizer (on-device when available, else the
 * default service). Sessions are restarted after every result/error — that is
 * inherent to this API, which is why sherpa is primary. This engine owns the
 * microphone itself, so no parallel AudioRecord/AAC capture is possible.
 *
 * Every session carries a generation token. Callbacks, delayed restarts, and
 * destroy calls from a superseded session are ignored, so a late callback from
 * a stopped session can never destroy or feed the current session.
 */
class AndroidSttEngine(
    private val context: Context,
    private val languageTag: String = "",
) : SttEngine {
    override val label: String = "Android SpeechRecognizer"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val stateLock = Any()
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var running = false
    private var generation: Long = 0L
    @Volatile private var startRealtimeMs: Long = 0
    /** Accumulated elapsed time from before a pause, so resumed sessions continue the timeline. */
    @Volatile private var baseElapsedMs: Long = 0
    private var sessionStartMs: Long = 0
    private var consecutiveErrors: Int = 0
    private var onPartialCb: ((String) -> Unit)? = null
    private var onSegmentCb: ((String, Long, Long) -> Unit)? = null
    private var onErrorCb: ((String) -> Unit)? = null

    override fun start(
        onPartial: (String) -> Unit,
        onSegment: (String, Long, Long) -> Unit,
        onError: (String) -> Unit,
    ) {
        onPartialCb = onPartial
        onSegmentCb = onSegment
        onErrorCb = onError
        val gen: Long
        val old: SpeechRecognizer?
        synchronized(stateLock) {
            consecutiveErrors = 0
            running = true
            generation += 1
            gen = generation
            old = recognizer
            recognizer = null
            startRealtimeMs = SystemClock.elapsedRealtime()
        }
        mainHandler.removeCallbacksAndMessages(null)
        if (old != null) {
            mainHandler.post { runCatching { old.destroy() } }
        }
        mainHandler.post { startSession(gen) }
    }

    private fun elapsed() = baseElapsedMs + (SystemClock.elapsedRealtime() - startRealtimeMs)

    override fun setElapsedBase(baseMs: Long) {
        synchronized(stateLock) {
            baseElapsedMs = baseMs
            startRealtimeMs = SystemClock.elapsedRealtime()
        }
    }

    private fun isCurrent(gen: Long): Boolean = synchronized(stateLock) {
        running && generation == gen
    }

    private fun startSession(gen: Long) {
        if (!isCurrent(gen)) return
        sessionStartMs = elapsed()
        val rec = try {
            if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        } catch (t: Throwable) {
            reportStartFailure(gen, t)
            return
        }
        synchronized(stateLock) {
            if (!running || generation != gen) {
                runCatching { rec.destroy() }
                return
            }
            recognizer = rec
        }
        val listener = object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                if (!isCurrent(gen)) return
                consecutiveErrors = 0
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (text.isNotBlank()) onSegmentCb?.invoke(text, sessionStartMs, elapsed())
                onPartialCb?.invoke("")
                destroyRecognizer(rec)
                restartSoon(gen, NORMAL_RESTART_DELAY_MS)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrent(gen)) return
                consecutiveErrors = 0
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                onPartialCb?.invoke(text)
            }

            override fun onError(error: Int) {
                if (!isCurrent(gen)) return
                onPartialCb?.invoke("")
                destroyRecognizer(rec)
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    SpeechRecognizer.ERROR_CLIENT -> {
                        consecutiveErrors = 0
                        restartSoon(gen, NORMAL_RESTART_DELAY_MS)
                    }
                    else -> {
                        consecutiveErrors += 1
                        val delayMs = minOf(
                            MAX_BACKOFF_DELAY_MS,
                            NORMAL_RESTART_DELAY_MS * (1L shl (consecutiveErrors - 1).coerceAtMost(5)),
                        )
                        onErrorCb?.invoke("Recognizer error $error (retrying)")
                        restartSoon(gen, delayMs)
                    }
                }
            }

            override fun onEndOfSpeech() = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }
        try {
            rec.setRecognitionListener(listener)
            val effectiveLanguage = languageTag.trim().ifEmpty { Locale.getDefault().toLanguageTag() }
            val intent = android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, effectiveLanguage)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            rec.startListening(intent)
        } catch (t: Throwable) {
            destroyRecognizer(rec)
            reportStartFailure(gen, t)
        }
    }

    private fun reportStartFailure(gen: Long, t: Throwable) {
        if (!isCurrent(gen)) return
        consecutiveErrors += 1
        val delayMs = minOf(
            MAX_BACKOFF_DELAY_MS,
            NORMAL_RESTART_DELAY_MS * (1L shl (consecutiveErrors - 1).coerceAtMost(5)),
        )
        onErrorCb?.invoke("Could not start Android recognizer: ${t.message}")
        restartSoon(gen, delayMs)
    }

    private fun restartSoon(gen: Long, delayMs: Long = NORMAL_RESTART_DELAY_MS) {
        if (!isCurrent(gen)) return
        mainHandler.postDelayed({ startSession(gen) }, delayMs)
    }

    private fun destroyRecognizer(rec: SpeechRecognizer?) {
        if (rec == null) return
        synchronized(stateLock) {
            if (recognizer === rec) recognizer = null
        }
        runCatching { rec.destroy() }
    }

    override fun stop() {
        val old: SpeechRecognizer?
        synchronized(stateLock) {
            running = false
            generation += 1
            old = recognizer
            recognizer = null
        }
        mainHandler.removeCallbacksAndMessages(null)
        if (old != null) {
            mainHandler.post { runCatching { old.destroy() } }
        }
    }

    private companion object {
        const val NORMAL_RESTART_DELAY_MS = 250L
        const val MAX_BACKOFF_DELAY_MS = 5_000L
    }
}
