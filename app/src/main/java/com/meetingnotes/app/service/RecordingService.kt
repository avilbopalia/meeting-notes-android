package com.meetingnotes.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.meetingnotes.app.audio.PlaybackCaptureHolder
import com.meetingnotes.app.MainActivity
import com.meetingnotes.app.R
import com.meetingnotes.app.audio.AacRecorder
import com.meetingnotes.app.audio.TtsSpeaker
import com.meetingnotes.app.data.EnginePref
import com.meetingnotes.app.data.LlmProvider
import com.meetingnotes.app.data.MeetingEntity
import com.meetingnotes.app.data.MeetingPointEntity
import com.meetingnotes.app.data.ParticipantEventEntity
import com.meetingnotes.app.data.SearchSource
import com.meetingnotes.app.data.SearchSourcesCodec
import com.meetingnotes.app.data.SegmentEntity
import com.meetingnotes.app.stt.AndroidSttEngine
import com.meetingnotes.app.stt.IndicConformerSttEngine
import com.meetingnotes.app.stt.ParakeetSttEngine
import com.meetingnotes.app.stt.SherpaSttEngine
import com.meetingnotes.app.stt.SttEngine
import com.meetingnotes.app.stt.SttModel
import com.meetingnotes.app.stt.SttModelSelector
import com.meetingnotes.app.widget.LastMeetingWidget
import com.meetingnotes.app.worker.DiarisationWorker
import com.meetingnotes.app.worker.buildSummarizer
import com.meetingnotes.app.worker.enqueueFinalSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class LiveSegment(val startMs: Long, val endMs: Long, val text: String)

data class LiveParticipantEvent(
    val kind: String,
    val title: String?,
    val body: String,
    val answer: String?,
    val offsetMs: Long,
    val searchQuery: String? = null,
    val searchSources: List<SearchSource> = emptyList(),
)

data class RecordingUiState(
    val isRecording: Boolean = false,
    /** Recording is paused (clock frozen, capture discarded) but the session is alive. */
    val isPaused: Boolean = false,
    val meetingId: Long? = null,
    val lastMeetingId: Long? = null,
    val startedAtMs: Long = 0,
    val elapsedMs: Long = 0,
    val partialText: String = "",
    val segments: List<LiveSegment> = emptyList(),
    val level: Float = 0f,
    val engineLabel: String = "",
    val error: String? = null,
    val statusMessage: String? = null,
    val participantEvents: List<LiveParticipantEvent> = emptyList(),
    val participantThinking: Boolean = false,
)

/** Process-wide recording state observed by the UI + overlay. */
object RecordingState {
    /** Low-frequency structural state (start/stop/pause/resume/segments/participant/error). */
    val flow = MutableStateFlow(RecordingUiState())

    /** High-frequency mic level (~16 Hz), isolated so full screens don't recompose. */
    val levelFlow = MutableStateFlow(0f)

    /** 500 ms recording clock, isolated so only timer UI recomposes. */
    val elapsedFlow = MutableStateFlow(0L)
}

class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Galadriel runs on her own single, lowest-priority thread: she is
     *  network-bound and must never compete with the mic/decode threads. */
    private val participantDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "galadriel").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }.asCoroutineDispatcher()
    private val app get() = com.meetingnotes.app.MeetingNotesApp.instance

    private var engine: SttEngine? = null
    private var audioRecord: AudioRecord? = null
    private var aacRecorder: AacRecorder? = null
    private var audioThread: Thread? = null
    private var preCaptureThread: Thread? = null
    @Volatile private var preCaptureStop = false
    private var tickerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var ttsSpeaker: TtsSpeaker? = null
    private var audioManager: AudioManager? = null
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var playbackRecorder: AudioRecord? = null
    private var playbackProjection: MediaProjection? = null
    private var playbackProjectionCallback: MediaProjection.Callback? = null
    private var playbackThread: Thread? = null
    private var playbackRate: Int = 16_000
    /** Playback chunk tagged with its capture realtime so it aligns with mic frames
     *  regardless of startup latency or pause/resume (mic clock freezes on pause). */
    private data class PlaybackChunk(val samples: FloatArray, val capturedAtRealtimeMs: Long)
    private val playbackQueue = ArrayBlockingQueue<PlaybackChunk>(40)
    private var playbackResamplePos: Double = 0.0
    private var playbackResampleTail: FloatArray = FloatArray(0)

    /** Input device types that carry their own microphone (wired/BT/USB headsets). */
    private val headsetMicTypes = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_USB_HEADSET,
    )
    private var audioFocusRequest: AudioFocusRequest? = null

    @Volatile private var recording = false
    private var meetingId: Long = -1
    private var startRealtimeMs: Long = 0
    private var startedAtWallMs: Long = 0
    private var useSherpa = false
    @Volatile private var finalizing = false

    // Pause/resume: while paused, the capture thread keeps draining the mic
    // (so hardware buffers never go stale) but discards frames; the elapsed
    // clock excludes paused time, keeping segment timestamps gapless.
    @Volatile private var paused = false
    @Volatile private var pausedByFocusLoss = false
    private var pauseStartedRealtimeMs: Long = 0
    private var totalPausedMs: Long = 0

    // Lifecycle serialization (1.3.1): start/stop are decided atomically under
    // lifecycleLock; sessionToken identifies the current session so a finishing
    // stop never stopSelf()s or overwrites a newer recording.
    private val lifecycleLock = Any()
    /** Serializes pause/resume/stop/bookmark (and startup) so actions cannot interleave. */
    private val lifecycleMutex = Mutex()
    @Volatile private var startInProgress = false
    @Volatile private var stopRequested = false
    @Volatile private var sessionToken = 0L
    private val flushMutex = Mutex()
    @Volatile private var overlayStarted = false
    @Volatile private var overlayDismissed = false
    @Volatile private var flushDuringPause = false
    @Volatile private var participantBackoffUntilMs = 0L

    private val segmentsBuffer = mutableListOf<LiveSegment>()
    @Volatile private var wordCount: Int = 0
    private var flushedCount = 0
    private var lastSegmentsEmitMs = 0L

    // Live participant state
    @Volatile private var participantEnabledSetting = true
    @Volatile private var participantPending = false
    private var participantJob: Job? = null
    private var participantSeq = 0
    private val seenBodies = mutableSetOf<String>()

    // Galadriel summon-by-name state
    @Volatile private var summonArmed = false
    @Volatile private var summonArmedAtMs = 0L
    @Volatile private var summonCooldownUntilMs = 0L
    private val summonBuffer = StringBuilder()

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                if (recording && !paused) {
                    pausedByFocusLoss = false
                    scope.launch {
                        pauseRecording(reason = "Paused — another app took audio focus")
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (recording && !paused) {
                    pausedByFocusLoss = true
                    scope.launch {
                        pauseRecording(reason = "Paused during audio interruption")
                    }
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (recording && paused && pausedByFocusLoss) {
                    pausedByFocusLoss = false
                    scope.launch { resumeRecording() }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // System restart after kill: never auto-start a phantom recording.
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_STOP -> {
                synchronized(lifecycleLock) { stopRequested = true }
                scope.launch { stopRecording() }
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                pausedByFocusLoss = false
                scope.launch { pauseRecording() }
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                pausedByFocusLoss = false
                scope.launch { resumeRecording() }
                return START_NOT_STICKY
            }
            ACTION_BOOKMARK -> {
                scope.launch { addBookmark() }
                return START_NOT_STICKY
            }
            else -> {
                val shouldStart = synchronized(lifecycleLock) {
                    if (recording || startInProgress || finalizing) false
                    else { startInProgress = true; stopRequested = false; true }
                }
                if (shouldStart) {
                    // Must foreground synchronously (ANR window), heavy init happens in the coroutine.
                    // A background caller (e.g. a Quick Settings tile or widget) can be
                    // rejected here by Android's foreground-service start restrictions;
                    // handle that as a failed start instead of crashing the process.
                    try {
                        createChannel()
                        startForegroundWithNotification("Starting\u2026")
                    } catch (t: Throwable) {
                        synchronized(lifecycleLock) {
                            recording = false
                            startInProgress = false
                            stopRequested = false
                        }
                        RecordingState.levelFlow.value = 0f
                        RecordingState.elapsedFlow.value = 0L
                        RecordingState.flow.update {
                            it.copy(
                                isRecording = false,
                                isPaused = false,
                                meetingId = null,
                                error = "Could not start recording: ${t.message}",
                            )
                        }
                        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    scope.launch {
                        try {
                            startRecording()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            synchronized(lifecycleLock) {
                                recording = false
                                startInProgress = false
                                stopRequested = false
                            }
                            RecordingState.levelFlow.value = 0f
                            RecordingState.elapsedFlow.value = 0L
                            RecordingState.flow.update {
                                it.copy(
                                    isRecording = false,
                                    isPaused = false,
                                    meetingId = null,
                                    error = "Could not start recording: ${t.message}",
                                )
                            }
                            releaseWakeLock()
                            abandonAudioFocus()
                            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                            stopSelf()
                        }
                    }
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        val wasRecording = recording
        val destroyMeetingId = meetingId
        val destroyDuration = elapsedMs()
        val appContext = applicationContext
        recording = false
        paused = false
        pausedByFocusLoss = false
        participantPending = false
        participantJob?.cancel()
        tickerJob?.cancel()
        unregisterAudioDeviceCallback()

        // Detach resources on the main thread and tear them down off-main:
        // joining capture/decode threads and stopping MediaCodec/AudioRecord can
        // take seconds and would otherwise ANR the process during destroy.
        val rec = audioRecord
        audioRecord = null
        val audioT = audioThread
        audioThread = null
        val eng = engine
        engine = null
        val aac = aacRecorder
        aacRecorder = null
        releaseWakeLock()
        abandonAudioFocus()
        val tts = ttsSpeaker
        ttsSpeaker = null
        ParticipantOverlayService.setStopListener(null)
        runCatching { ParticipantOverlayService.stop(appContext) }
        overlayStarted = false
        overlayDismissed = false
        RecordingState.levelFlow.value = 0f
        RecordingState.elapsedFlow.value = 0L
        if (wasRecording) {
            finalizing = true
            RecordingState.flow.update {
                it.copy(
                    isRecording = false,
                    isPaused = false,
                    meetingId = null,
                    partialText = "",
                    participantThinking = false,
                )
            }
        }
        scope.cancel()

        // Best-effort finalize if the system kills us mid-recording. Use the
        // process-lifetime scope so it is not tied to this destroyed service.
        Thread({
            runCatching { stopPreCapture() }
            runCatching { stopPlaybackCapture() }
            runCatching { rec?.stop(); rec?.release() }
            runCatching { audioT?.join(1_500) }
            runCatching { eng?.stop() }
            val destroyAudioPath = runCatching {
                aac?.stop()
                aac?.resultFile()?.absolutePath
            }.getOrNull()
            runCatching { tts?.shutdown() }
            runCatching { participantDispatcher.close() }
            finalizing = false
            if (wasRecording && destroyMeetingId > 0) {
                app.applicationScope.launch {
                    runCatching {
                        flushToDbFor(destroyMeetingId)
                        val dao = app.database.meetingDao()
                        dao.getById(destroyMeetingId)?.let { current ->
                            val lastEnd = synchronized(segmentsBuffer) { segmentsBuffer.lastOrNull()?.endMs }
                            val dur = current.durationMs.takeIf { it > 0 } ?: lastEnd ?: destroyDuration
                            dao.update(
                                current.copy(
                                    endedAt = current.endedAt ?: System.currentTimeMillis(),
                                    durationMs = dur,
                                    audioPath = current.audioPath ?: destroyAudioPath,
                                    status = if (current.status == "RECORDING") "RECORDED" else current.status,
                                )
                            )
                        }
                        LastMeetingWidget.updateAll(appContext)
                    }
                }
            }
        }, "recording-teardown").apply { isDaemon = true; start() }
        super.onDestroy()
    }

    private fun elapsedMs(): Long {
        if (startRealtimeMs == 0L) return 0
        val now = SystemClock.elapsedRealtime()
        val pausedSpan = totalPausedMs + if (paused) now - pauseStartedRealtimeMs else 0
        return (now - startRealtimeMs - pausedSpan).coerceAtLeast(0)
    }

    /** Pause: freeze the clock, finalize the current utterance, discard capture until resume. */
    private suspend fun pauseRecording(reason: String? = null) {
        awaitStartup()
        lifecycleMutex.withLock {
            if (!recording || paused) return@withLock
            val myToken = sessionToken
            // Freeze the clock and stop accepting new capture BEFORE flushing, so
            // frames arriving during the flush cannot extend the timeline. The
            // flush callback is explicitly allowed through the pause guard.
            paused = true
            pauseStartedRealtimeMs = SystemClock.elapsedRealtime()
            participantPending = false
            participantJob?.cancel()
            participantJob = null
            summonArmed = false
            synchronized(summonBuffer) { summonBuffer.clear() }
            flushDuringPause = true
            try {
                if (!useSherpa) runCatching { engine?.stop() }
                runCatching { engine?.flushSegment() }
            } finally {
                flushDuringPause = false
            }
            if (sessionToken == myToken) {
                flushToDb()
                releaseWakeLock()
                RecordingState.levelFlow.value = 0f
                RecordingState.flow.update {
                    it.copy(
                        isPaused = true,
                        partialText = "",
                        statusMessage = reason ?: it.statusMessage,
                    )
                }
                runCatching { updateNotification() }
            }
        }
    }

    /** Deterministic talking-point coverage: a point counts as covered when at
     *  least two of its (>=4-char) keywords appear in a segment (one if it has only one). */
    private suspend fun checkPointCoverage(segmentText: String, segmentEndMs: Long) {
        if (meetingId <= 0) return
        val dao = app.database.meetingDao()
        val uncovered = dao.getPoints(meetingId).filter { it.coveredOffsetMs == null }
        if (uncovered.isEmpty()) return
        val lower = segmentText.lowercase()
        for (point in uncovered) {
            val keywords = KEYWORD_REGEX.findAll(point.text.lowercase())
                .map { it.value.trim('\'') }.filter { it.length >= 4 }.toSet()
            if (keywords.isEmpty()) continue
            val hits = keywords.count { kw -> kw in lower }
            val needed = if (keywords.size == 1) 1 else 2
            if (hits >= needed) dao.markPointCovered(point.id, segmentEndMs)
        }
    }

    /** Bookmark at the current offset: persisted as a BOOKMARK participant event
     *  (shows in the live feed + Detail Galadriel timeline). Works while paused too. */
    private suspend fun addBookmark() {
        awaitStartup()
        lifecycleMutex.withLock {
            if (!recording || meetingId <= 0) return@withLock
            val targetMeetingId = meetingId
            val myToken = sessionToken
            val seq = synchronized(this) { participantSeq++ }
            val offset = elapsedMs()
            val entity = ParticipantEventEntity(
                meetingId = targetMeetingId,
                seq = seq,
                offsetMs = offset,
                kind = "BOOKMARK",
                title = null,
                body = "Bookmark",
                answer = null,
                createdAt = System.currentTimeMillis(),
            )
            runCatching { app.database.meetingDao().insertParticipantEvents(listOf(entity)) }
            if (sessionToken == myToken && recording) {
                RecordingState.flow.update {
                    it.copy(
                        participantEvents = it.participantEvents +
                            LiveParticipantEvent("BOOKMARK", null, "Bookmark", null, offset)
                    )
                }
            }
        }
    }

    /** Resume: fold the paused span into the clock exclusion and keep capturing. */
    private suspend fun resumeRecording() {
        awaitStartup()
        lifecycleMutex.withLock {
            if (!recording || !paused) return@withLock
            val myToken = sessionToken
            val now = SystemClock.elapsedRealtime()
            totalPausedMs += now - pauseStartedRealtimeMs
            pauseStartedRealtimeMs = 0L
            paused = false
            pausedByFocusLoss = false
            acquireWakeLock()
            if (!useSherpa) {
                // AndroidSTT was stopped on pause; restart it on the session timeline.
                val frozenElapsed = elapsedMs()
                val currentEngine = engine
                currentEngine?.setElapsedBase(frozenElapsed)
                currentEngine?.start(
                    onPartial = { text ->
                        if (sessionToken == myToken && !paused) {
                            RecordingState.flow.update { it.copy(partialText = text) }
                        }
                    },
                    onSegment = { text, start, end ->
                        if (sessionToken != myToken || paused || !recording) return@start
                        val segment = LiveSegment(start, end, text)
                        recordSegment(segment)
                        detectSummon(text)
                        scope.launch { flushToDb() }
                        scope.launch { checkPointCoverage(text, end) }
                        scheduleParticipantTurn()
                    },
                    onError = { message ->
                        if (sessionToken == myToken) {
                            RecordingState.flow.update { it.copy(error = message) }
                        }
                    },
                )
            }
            if (sessionToken == myToken) {
                RecordingState.flow.update { it.copy(isPaused = false, statusMessage = null) }
                runCatching { updateNotification() }
            }
        }
    }

    private fun requestAudioFocus() {
        val manager = (getSystemService(AUDIO_SERVICE) as? AudioManager) ?: return
        audioManager = manager
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(audioFocusListener)
            .build()
        audioFocusRequest = req
        runCatching { manager.requestAudioFocus(req) }
    }

    private fun abandonAudioFocus() {
        val manager = audioManager
        val req = audioFocusRequest
        if (manager != null && req != null) {
            runCatching { manager.abandonAudioFocusRequest(req) }
        }
        audioFocusRequest = null
    }

    private fun audioMgr(): AudioManager? =
        audioManager ?: (getSystemService(AUDIO_SERVICE) as? AudioManager)?.also { audioManager = it }

    private fun inputDevices(): Array<AudioDeviceInfo> = runCatching {
        audioMgr()?.getDevices(AudioManager.GET_DEVICES_INPUTS) ?: emptyArray()
    }.getOrDefault(emptyArray())

    /**
     * Headphone rule: when a headset with its own mic is connected, Android would
     * otherwise route capture to that mic (mouth-close, directional) and room
     * voices barely reach the transcript. Prefer the built-in mic instead so the
     * whole room is captured. No-op when no headset mic is present.
     */
    private fun preferBuiltinMic(rec: AudioRecord) {
        runCatching {
            val devices = inputDevices()
            if (devices.none { it.isSource && it.type in headsetMicTypes }) return
            val builtin = devices.firstOrNull {
                it.isSource && it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC
            } ?: return
            rec.setPreferredDevice(builtin)
        }
    }

    private fun registerAudioDeviceCallback() {
        if (audioDeviceCallback != null) return
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                val rec = audioRecord ?: return
                if (addedDevices.any { it.isSource && it.type in headsetMicTypes }) {
                    preferBuiltinMic(rec)
                }
            }
        }
        runCatching { audioMgr()?.registerAudioDeviceCallback(cb, null) }
            .getOrNull()
            ?.let { audioDeviceCallback = cb }
    }

    private fun unregisterAudioDeviceCallback() {
        val cb = audioDeviceCallback ?: return
        audioDeviceCallback = null
        runCatching { audioMgr()?.unregisterAudioDeviceCallback(cb) }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): AudioRecord? {
        val sampleRate = 16000
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return null
        fun create(source: Int): AudioRecord? = runCatching {
            val rec = AudioRecord(
                source, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer * 8, sampleRate * 2),
            )
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                preferBuiltinMic(rec)
                rec
            } else { rec.release(); null }
        }.getOrNull()
        return create(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            ?: create(MediaRecorder.AudioSource.MIC)
    }

    /** Stops and joins the temporary auto-language probe capture thread. */
    private fun stopPreCapture() {
        preCaptureStop = true
        val thread = preCaptureThread
        preCaptureThread = null
        runCatching { thread?.join(600) }
    }

    /**
     * Starts a short-lived mic reader that keeps draining AudioRecord while the
     * language detector runs, so no speech is dropped before the chosen engine
     * takes over.
     */
    private fun startPreCapture(
        rec: AudioRecord,
        frames: MutableList<ShortArray>,
        sampleCount: AtomicLong,
    ) {
        preCaptureStop = false
        preCaptureThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ShortArray(1600)
            var consecutiveErrors = 0
            while (!preCaptureStop && recording) {
                val read = runCatching { rec.read(buffer, 0, buffer.size) }.getOrDefault(-1)
                if (read <= 0) {
                    if (preCaptureStop || !recording) break
                    consecutiveErrors += 1
                    if (consecutiveErrors >= 20) break
                    runCatching { Thread.sleep(20) }
                    continue
                }
                consecutiveErrors = 0
                val copy = buffer.copyOf(read)
                synchronized(frames) {
                    frames.add(copy)
                    sampleCount.addAndGet(read.toLong())
                }
            }
        }, "language-probe-capture").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun snapshotProbeFloats(frames: MutableList<ShortArray>, maxSamples: Int): FloatArray {
        synchronized(frames) {
            val total = frames.sumOf { it.size }
            val take = minOf(total, maxSamples)
            if (take <= 0) return FloatArray(0)
            val skip = total - take
            val out = FloatArray(take)
            var seen = 0
            var outOffset = 0
            for (frame in frames) {
                val frameEnd = seen + frame.size
                if (frameEnd <= skip) {
                    seen = frameEnd
                    continue
                }
                val from = maxOf(0, skip - seen)
                val n = minOf(frame.size - from, take - outOffset)
                for (i in 0 until n) out[outOffset + i] = frame[from + i] / 32768f
                outOffset += n
                seen = frameEnd
                if (outOffset >= take) break
            }
            return out
        }
    }

    private fun rmsOf(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (sample in samples) sum += sample.toDouble() * sample
        return kotlin.math.sqrt(sum / samples.size).toFloat()
    }

    private fun createOfflineEngine(model: SttModel): SttEngine = when (model) {
        SttModel.PARAKEET -> ParakeetSttEngine(app.modelManager.filesFor(model))
        SttModel.HINDI, SttModel.GUJARATI ->
            IndicConformerSttEngine(app.modelManager.filesFor(model))
        else -> SherpaSttEngine(app.modelManager.filesFor(model))
    }

    /** Waits for an in-flight startup to finish before an action touches session state. */
    private suspend fun awaitStartup() {
        while (synchronized(lifecycleLock) { startInProgress }) delay(50)
    }

    private suspend fun startRecording() = lifecycleMutex.withLock { startRecordingLocked() }

    private suspend fun startRecordingLocked() {
        val stopEarly = synchronized(lifecycleLock) {
            if (stopRequested && !recording) {
                stopRequested = false
                startInProgress = false
                true
            } else false
        }
        if (stopEarly) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return
        }
        if (recording) {
            synchronized(lifecycleLock) { startInProgress = false }
            return
        }
        while (finalizing) delay(200) // previous meeting still finalizing in the background

        // Ensure startup DB recovery has completed before inserting a new RECORDING row.
        app.awaitStartupRecovery()

        val myToken = synchronized(lifecycleLock) {
            if (recording) {
                startInProgress = false
                -1L
            } else {
                recording = true
                sessionToken += 1
                sessionToken
            }
        }
        if (myToken < 0L) return

        // Free-storage pre-check (>= 20 MB) before touching DB or hardware.
        val availableBytes = runCatching { StatFs(filesDir.absolutePath).availableBytes }
            .getOrDefault(Long.MAX_VALUE)
        if (availableBytes < MIN_FREE_STORAGE_BYTES) {
            failStartupBeforeCommit("Not enough free storage (need at least 20 MB) to start recording.")
            return
        }

        startedAtWallMs = System.currentTimeMillis()
        startRealtimeMs = SystemClock.elapsedRealtime()
        flushedCount = 0
        participantSeq = 0
        paused = false
        pausedByFocusLoss = false
        totalPausedMs = 0
        pauseStartedRealtimeMs = 0
        summonArmed = false
        summonCooldownUntilMs = 0
        synchronized(summonBuffer) { summonBuffer.clear() }
        participantPending = false
        overlayDismissed = false
        synchronized(seenBodies) { seenBodies.clear() }
        synchronized(segmentsBuffer) { segmentsBuffer.clear() }
        lastSegmentsEmitMs = 0L
        wordCount = 0

        val settings = app.settings.snapshot()
        participantEnabledSetting = settings.participantEnabled
        val fallbackModel = settings.sttModel
        val autoPickWanted = settings.autoSelectModel && settings.enginePref != EnginePref.ANDROID
        val fallbackAvailable = app.modelManager.isDownloaded(fallbackModel)
        val languageDetectorReady = autoPickWanted && app.languageIdModels.isReady()
        val downloadedModels = if (autoPickWanted && languageDetectorReady) {
            SttModel.entries.filter { app.modelManager.isDownloaded(it) }
        } else {
            emptyList()
        }
        val autoPickReady = autoPickWanted && languageDetectorReady && downloadedModels.isNotEmpty()
        var selectedModel = fallbackModel
        val modelAvailable = fallbackAvailable || autoPickReady
        useSherpa = when (settings.enginePref) {
            EnginePref.SHERPA -> modelAvailable
            EnginePref.ANDROID -> false
            EnginePref.AUTO -> modelAvailable
        }
        val playbackExpected = useSherpa &&
            settings.playbackCaptureEnabled &&
            PlaybackCaptureHolder.hasConsent() &&
            PlaybackCaptureHolder.headsetOutputConnected(applicationContext)
        if (!playbackExpected) PlaybackCaptureHolder.clear()

        // Prepare playback capture BEFORE startForeground: Android 14+ requires
        // the mediaProjection FGS type to be declared at start time for the
        // projection to be usable. Only declare it when this session will
        // actually attempt playback capture (engine + setting + headphones + consent).
        createChannel()
        startForegroundWithNotification("Starting…", playbackExpected)

        acquireWakeLock()
        requestAudioFocus()

        var engineInstance: SttEngine
        var preparedRecorder: AudioRecord? = null
        var bufferedProbeFrames: MutableList<ShortArray>? = null
        var autoDetectedLanguage: String? = null
        var autoPickNotice: String? = null
        if (useSherpa) {
            preparedRecorder = createAudioRecord()
            if (preparedRecorder == null) {
                failStartupBeforeCommit("Microphone could not be opened — recording not started.")
                return
            }
            audioRecord = preparedRecorder
            registerAudioDeviceCallback()

            if (autoPickReady) {
                runCatching {
                    (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                        .notify(NOTIF_ID, buildNotification("Detecting language…"))
                }
                RecordingState.flow.update {
                    it.copy(statusMessage = "Listening to detect the spoken language…")
                }
                val recorderStarted = runCatching {
                    preparedRecorder.startRecording()
                    preparedRecorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
                }.getOrDefault(false)
                if (!recorderStarted) {
                    failStartupBeforeCommit("Microphone could not be started — recording not started.")
                    return
                }
                val probeFrames = mutableListOf<ShortArray>()
                val probeSamples = AtomicLong(0L)
                startPreCapture(preparedRecorder, probeFrames, probeSamples)
                val probeWindowSamples = AUTO_LANGUAGE_PROBE_MS * 16L
                val probeDeadline = SystemClock.elapsedRealtime() + AUTO_LANGUAGE_PROBE_MAX_WAIT_MS
                var probeFloats = FloatArray(0)
                var probeRms = 0f
                var waitedPastWindow = false
                while (SystemClock.elapsedRealtime() < probeDeadline) {
                    if (synchronized(lifecycleLock) { stopRequested } || !recording) {
                        stopPreCapture()
                        failStartupBeforeCommit(null)
                        return
                    }
                    val captured = probeSamples.get()
                    if (captured >= probeWindowSamples) {
                        val candidate = snapshotProbeFloats(probeFrames, probeWindowSamples.toInt())
                        val candidateRms = rmsOf(candidate)
                        // If the user hasn't started speaking yet, keep listening and slide
                        // the 4 s detector window forward up to the deadline.
                        if (candidateRms >= SPEECH_PROBE_RMS_THRESHOLD) {
                            probeFloats = candidate
                            probeRms = candidateRms
                            waitedPastWindow = true
                            break
                        }
                    }
                    delay(25)
                }
                if (!waitedPastWindow) {
                    probeFloats = snapshotProbeFloats(probeFrames, probeWindowSamples.toInt())
                    probeRms = rmsOf(probeFloats)
                }
                val detectedLanguage = if (probeFloats.size >= 16_000 &&
                    probeRms >= SPEECH_PROBE_RMS_THRESHOLD
                ) {
                    withContext(Dispatchers.Default) { app.languageIdModels.detect(probeFloats) }
                } else {
                    null
                }
                if (synchronized(lifecycleLock) { stopRequested } || !recording) {
                    stopPreCapture()
                    failStartupBeforeCommit(null)
                    return
                }
                autoDetectedLanguage = detectedLanguage
                val chosen = SttModelSelector.pickForLanguage(
                    languageCode = detectedLanguage,
                    downloaded = downloadedModels.toSet(),
                    fallback = fallbackModel,
                )
                if (chosen == null) {
                    stopPreCapture()
                    failStartupBeforeCommit("No offline model is available — download one in Settings.")
                    return
                }
                selectedModel = chosen
                autoPickNotice = if (detectedLanguage == null) {
                    "Language not detected from the first few seconds — using ${chosen.label}."
                } else {
                    val preferred = SttModelSelector.preferredModelsForLanguage(detectedLanguage)
                    if (chosen !in preferred) {
                        val detectedName = SttModelSelector.languageDisplayName(detectedLanguage)
                            ?: detectedLanguage
                        val needed = preferred.firstOrNull()?.label
                        if (needed != null) {
                            "Detected $detectedName, but $needed is not downloaded — using ${chosen.label}."
                        } else {
                            null
                        }
                    } else null
                }
                bufferedProbeFrames = probeFrames
            }
        }

        engineInstance = if (useSherpa) {
            createOfflineEngine(selectedModel)
        } else {
            AndroidSttEngine(applicationContext, settings.sttLanguageTag)
        }
        engine = engineInstance

        if (useSherpa) {
            val pbRec = createPlaybackRecorder()
            if (pbRec != null) {
                playbackRecorder = pbRec
                if (!startPlaybackThread(pbRec)) {
                    stopPlaybackCapture()
                    RecordingState.flow.update {
                        it.copy(error = "Call-audio capture could not start \u2014 recording mic only")
                    }
                }
            }
        }

        val startupEngineError = AtomicReference<String?>(null)
        val startupCommitted = AtomicBoolean(false)

        engineInstance.start(
            onPartial = { text ->
                if (sessionToken != myToken || paused) return@start
                RecordingState.flow.update { it.copy(partialText = text) }
            },
            onSegment = { text, start, end ->
                if (sessionToken != myToken || (paused && !flushDuringPause) ||
                    (!recording && !finalizing)
                ) return@start
                val segment = LiveSegment(start, end, text)
                recordSegment(segment)
                detectSummon(text)
                scope.launch { flushToDb() }
                scope.launch { checkPointCoverage(text, end) }
                scheduleParticipantTurn()
            },
            onError = { message ->
                if (sessionToken != myToken) return@start
                if (!startupCommitted.get()) {
                    startupEngineError.compareAndSet(null, message)
                }
                RecordingState.flow.update { it.copy(error = message) }
            },
        )

        if (synchronized(lifecycleLock) { stopRequested }) {
            failStartupBeforeCommit(null)
            return
        }
        startupEngineError.get()?.let { err ->
            failStartupBeforeCommit(err)
            return
        }

        val dao = app.database.meetingDao()
        val draftPoints = settings.preMeetingPoints
        var insertedId = -1L
        var pointsCleared = false
        try {
            insertedId = dao.insert(
                MeetingEntity(
                    createdAt = startedAtWallMs,
                    status = "RECORDING",
                    engine = engineInstance.label,
                )
            )
            meetingId = insertedId
            if (draftPoints.isNotEmpty()) {
                dao.insertPoints(draftPoints.mapIndexed { idx, text ->
                    MeetingPointEntity(meetingId = insertedId, seq = idx, text = text)
                })
            }

            if (useSherpa) {
                val dir = File(filesDir, "meetings").apply { mkdirs() }
                val recorder = AacRecorder(
                    dir = dir,
                    baseName = "meeting-$insertedId",
                    onWriteError = { err ->
                        RecordingState.flow.update {
                            it.copy(error = "Audio storage error: ${err.message ?: err.javaClass.simpleName}")
                        }
                    },
                )
                recorder.start()
                aacRecorder = recorder
                val buffered = bufferedProbeFrames
                if (buffered != null) {
                    stopPreCapture()
                    val frames = synchronized(buffered) { buffered.toList() }
                    buffered.clear()
                    var totalSamples = 0L
                    for (frame in frames) {
                        recorder.writePcm(frame)
                        val floats = FloatArray(frame.size) { frame[it] / 32768f }
                        totalSamples += frame.size
                        val elapsed = (totalSamples * 1000L) / 16_000L
                        engineInstance.acceptPcm(floats, elapsed)
                    }
                    if (totalSamples > 0L) {
                        startRealtimeMs = SystemClock.elapsedRealtime() - (totalSamples * 1000L) / 16_000L
                    }
                } else {
                    preparedRecorder?.startRecording()
                }
                startAudioCaptureLoop(preparedRecorder!!)
            }

            if (draftPoints.isNotEmpty()) {
                app.settings.setPreMeetingPoints(emptyList())
                pointsCleared = true
            }
            startupCommitted.set(true)
        } catch (e: CancellationException) {
            rollbackStartup(insertedId, draftPoints, pointsCleared)
            throw e
        } catch (t: Throwable) {
            rollbackStartup(insertedId, draftPoints, pointsCleared)
            failStartupBeforeCommit("Could not start recording: ${t.message ?: t.javaClass.simpleName}")
            return
        }

        RecordingState.levelFlow.value = 0f
        RecordingState.elapsedFlow.value = 0L
        RecordingState.flow.update {
            RecordingUiState(
                isRecording = true,
                isPaused = false,
                meetingId = meetingId,
                lastMeetingId = it.lastMeetingId,
                startedAtMs = startedAtWallMs,
                statusMessage = autoPickNotice,
                engineLabel = engineInstance.label + when {
                    useSherpa && autoDetectedLanguage != null ->
                        " · auto: $autoDetectedLanguage"
                    !useSherpa && settings.enginePref == EnginePref.SHERPA ->
                        " (Sherpa model not downloaded — install it in Settings)"
                    !useSherpa -> " (no audio file in this mode)"
                    else -> ""
                },
            )
        }

        if (settings.overlayEnabled && Settings.canDrawOverlays(this)) {
            ParticipantOverlayService.setStopListener { userClosed ->
                overlayStarted = false
                if (userClosed) overlayDismissed = true
            }
            overlayStarted = ParticipantOverlayService.start(applicationContext)
            if (!overlayStarted) ParticipantOverlayService.setStopListener(null)
        }
        startTicker()
        synchronized(lifecycleLock) { startInProgress = false }
    }

    private suspend fun rollbackStartup(
        insertedId: Long,
        draftPoints: List<String>,
        pointsCleared: Boolean,
    ) {
        recording = false
        unregisterAudioDeviceCallback()
        stopPreCapture()
        stopPlaybackCapture()
        runCatching { audioRecord?.stop(); audioRecord?.release() }
        audioRecord = null
        runCatching { audioThread?.join(500) }
        audioThread = null
        runCatching { engine?.stop() }
        engine = null
        runCatching { aacRecorder?.stop() }
        aacRecorder = null
        releaseWakeLock()
        if (insertedId > 0L) {
            runCatching { app.database.meetingDao().deleteById(insertedId) }
            runCatching {
                val dir = File(filesDir, "meetings")
                File(dir, "meeting-$insertedId.wav").delete()
                File(dir, "meeting-$insertedId.m4a").delete()
            }
        }
        if (pointsCleared && draftPoints.isNotEmpty()) {
            runCatching { app.settings.setPreMeetingPoints(draftPoints) }
        }
        meetingId = -1L
    }

    private fun failStartupBeforeCommit(errorMessage: String?) {
        recording = false
        meetingId = -1L
        unregisterAudioDeviceCallback()
        stopPreCapture()
        stopPlaybackCapture()
        runCatching { audioRecord?.stop(); audioRecord?.release() }
        audioRecord = null
        runCatching { engine?.stop() }
        engine = null
        runCatching { aacRecorder?.stop() }
        aacRecorder = null
        releaseWakeLock()
        abandonAudioFocus()
        RecordingState.levelFlow.value = 0f
        RecordingState.elapsedFlow.value = 0L
        RecordingState.flow.update {
            it.copy(
                isRecording = false,
                isPaused = false,
                meetingId = null,
                partialText = "",
                statusMessage = null,
                participantThinking = false,
                error = errorMessage ?: it.error,
            )
        }
        synchronized(lifecycleLock) {
            startInProgress = false
            stopRequested = false
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    /**
     * Creates the playback-capture recorder (device output audio: online-call
     * participants, videos) when the user enabled it in Settings AND granted the
     * per-session MediaProjection consent in Home. Null = record mic-only.
     */
    private suspend fun createPlaybackRecorder(): AudioRecord? {
        if (!app.settings.snapshot().playbackCaptureEnabled) {
            PlaybackCaptureHolder.clear()
            return null
        }
        // Headphones off (speaker mode): the mic already hears device output,
        // so playback capture stays off and consent is not consumed.
        if (!PlaybackCaptureHolder.headsetOutputConnected(applicationContext)) {
            PlaybackCaptureHolder.clear()
            return null
        }
        if (!PlaybackCaptureHolder.hasConsent()) {
            android.util.Log.w("RecordingService", "Call-audio capture on but no fresh consent (e.g. tile start) — mic only")
            return null
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        if (manager == null) {
            PlaybackCaptureHolder.clear()
            return null
        }
        val (code, data) = PlaybackCaptureHolder.consume()
            ?: run {
                android.util.Log.w("RecordingService", "Call-audio consent expired or already used — mic only")
                return null
            }
        val projection = runCatching { manager.getMediaProjection(code, data) }.getOrNull()
        if (projection == null) {
            PlaybackCaptureHolder.clear()
            return null
        }
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                scope.launch { stopPlaybackCapture() }
            }
        }
        val registered = runCatching {
            projection.registerCallback(callback, Handler(Looper.getMainLooper()))
        }.isSuccess
        if (!registered) {
            runCatching { projection.stop() }
            return null
        }
        playbackProjection = projection
        playbackProjectionCallback = callback

        fun cleanupProjection() {
            runCatching { projection.unregisterCallback(callback) }
            runCatching { projection.stop() }
            if (playbackProjection === projection) playbackProjection = null
            if (playbackProjectionCallback === callback) playbackProjectionCallback = null
        }

        val config = runCatching {
            AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .addMatchingUsage(AudioAttributes.USAGE_ASSISTANT)
                .build()
        }.getOrNull()
        if (config == null) {
            android.util.Log.w("RecordingService", "Playback capture config unavailable — mic only")
            cleanupProjection()
            return null
        }
        for (rate in listOf(16_000, 48_000, 44_100)) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT,
            )
            val bufferBytes = maxOf(if (minBuf > 0) minBuf else rate * 2, rate)
            val rec = runCatching {
                AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .build()
            }.getOrNull() ?: continue
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                playbackRate = rate
                return rec
            }
            rec.release()
        }
        android.util.Log.w("RecordingService", "Playback capture recorder init failed — mic only")
        RecordingState.flow.update {
            it.copy(error = "Call-audio capture unavailable on this device \u2014 recording mic only")
        }
        cleanupProjection()
        return null
    }

    private fun startPlaybackThread(rec: AudioRecord): Boolean {
        val started = runCatching {
            rec.startRecording()
            rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrDefault(false)
        if (!started) {
            android.util.Log.w("RecordingService", "Playback capture start failed — mic only")
            return false
        }
        playbackThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buf = FloatArray((playbackRate / 10).coerceAtLeast(160))
            while (playbackRecorder === rec) {
                val n = runCatching { rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING) }
                    .getOrDefault(-1)
                if (n <= 0) {
                    if (playbackRecorder !== rec) break
                    Thread.sleep(20)
                    continue
                }
                val out = resampleContinuous(buf, n, playbackRate)
                if (out.isNotEmpty()) {
                    val chunk = PlaybackChunk(out, SystemClock.elapsedRealtime())
                    if (!playbackQueue.offer(chunk)) {
                        playbackQueue.poll()
                        playbackQueue.offer(chunk)
                    }
                }
            }
        }, "playback-capture").apply { isDaemon = true; priority = Thread.MAX_PRIORITY; start() }
        return true
    }

    /**
     * Continuous linear resampler with fractional-position carry across calls:
     * each output sample's source position advances by exactly srcRate/16000,
     * and the last source sample plus the fractional position are kept for the
     * next call. No per-chunk truncation drift.
     */
    private fun resampleContinuous(src: FloatArray, count: Int, srcRate: Int): FloatArray {
        if (count <= 0) return FloatArray(0)
        if (srcRate == 16_000) {
            return src.copyOf(count)
        }
        val input = if (playbackResampleTail.isEmpty()) src.copyOf(count)
        else FloatArray(playbackResampleTail.size + count).also {
            playbackResampleTail.copyInto(it)
            src.copyInto(it, playbackResampleTail.size, 0, count)
        }
        val ratio = srcRate.toDouble() / 16_000.0
        val out = ArrayList<Float>(count)
        var pos = playbackResamplePos
        while (true) {
            val i0 = pos.toInt()
            val i1 = i0 + 1
            if (i1 >= input.size) break
            val f = (pos - i0).toFloat()
            out.add(input[i0] * (1f - f) + input[i1] * f)
            pos += ratio
        }
        // Keep one source sample of tail plus the leftover fraction.
        val consumed = pos.toInt()
        playbackResampleTail = input.copyOfRange(consumed, input.size)
        playbackResamplePos = pos - consumed
        return out.toFloatArray()
    }

    @Synchronized
    private fun stopPlaybackCapture() {
        val rec = playbackRecorder
        playbackRecorder = null
        runCatching { rec?.stop() }
        playbackThread?.let { runCatching { it.join(800) } }
        playbackThread = null
        runCatching { rec?.release() }
        val proj = playbackProjection
        val cb = playbackProjectionCallback
        playbackProjection = null
        playbackProjectionCallback = null
        if (proj != null && cb != null) runCatching { proj.unregisterCallback(cb) }
        runCatching { proj?.stop() }
        PlaybackCaptureHolder.clear()
        playbackQueue.clear()
        playbackResamplePos = 0.0
        playbackResampleTail = FloatArray(0)
    }

    private fun startAudioCaptureLoop(recorder: AudioRecord) {
        audioThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ShortArray(1600) // 100 ms frames
            var consecutiveReadErrors = 0
            var lastLevelEmitMs = 0L
            while (recording) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    if (paused && read == 0) {
                        Thread.sleep(100)
                        continue
                    }
                    consecutiveReadErrors += 1
                    if (consecutiveReadErrors >= 20) {
                        val msg = if (paused) {
                            "Microphone unavailable while paused \u2014 recording stopped"
                        } else {
                            "Microphone read failed \u2014 recording stopped"
                        }
                        RecordingState.flow.update { it.copy(error = msg) }
                        scope.launch { stopRecording() }
                        break
                    }
                    Thread.sleep(if (paused) 100 else 50)
                    continue
                }
                consecutiveReadErrors = 0
                if (paused) {
                    while (playbackQueue.poll() != null) { /* drain capture audio too */ }
                    continue // drain + discard: no WAV, no STT, clock frozen
                }
                var samples = buffer.copyOf(read)
                if (playbackRecorder != null) {
                    // Drop chunks that are more than ~250 ms behind the current mic
                    // frame; both timestamps are SystemClock.elapsedRealtime so
                    // startup latency and pause/resume cannot desync them.
                    val nowRealtime = SystemClock.elapsedRealtime()
                    var pb = playbackQueue.poll()
                    while (pb != null && nowRealtime - pb.capturedAtRealtimeMs > 250) pb = playbackQueue.poll()
                    if (pb != null) {
                        val mixed = ShortArray(read)
                        for (i in 0 until read) {
                            val p = if (i < pb.samples.size) pb.samples[i] else 0f
                            val v = samples[i].toInt() + (p * 29491f).toInt() // 0.9 x full scale
                            mixed[i] = v.coerceIn(-32768, 32767).toShort()
                        }
                        samples = mixed
                    }
                    while (playbackQueue.size > 20) playbackQueue.poll() // stay realtime
                }
                aacRecorder?.writePcm(samples)
                val floats = FloatArray(read) { samples[it] / 32768f }
                val now = SystemClock.elapsedRealtime()
                if (now - lastLevelEmitMs >= LEVEL_THROTTLE_MS) {
                    lastLevelEmitMs = now
                    var sum = 0.0
                    for (s in samples) sum += (s.toDouble() / 32768.0).let { it * it }
                    val rms = kotlin.math.sqrt(sum / read).toFloat()
                    RecordingState.levelFlow.value = (rms * 4f).coerceIn(0f, 1f)
                }
                engine?.acceptPcm(floats, elapsedMs())
            }
        }, "mic-capture").apply { isDaemon = true; priority = Thread.MAX_PRIORITY; start() }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            var lastFlushAt = 0L
            var lastNotifyAt = 0L
            var lastSettingsAt = 0L
            while (recording) {
                val elapsed = elapsedMs()
                val pausedSnapshot = paused
                val pausedElapsed = if (pausedSnapshot && pauseStartedRealtimeMs > 0L) {
                    (SystemClock.elapsedRealtime() - pauseStartedRealtimeMs).coerceAtLeast(0L)
                } else {
                    0L
                }
                val autoStopReason = checkAutoStopReason(elapsed, pausedSnapshot, pausedElapsed)
                if (autoStopReason != null) {
                    RecordingState.flow.update { it.copy(statusMessage = autoStopReason) }
                    scope.launch { stopRecording() }
                    break
                }
                RecordingState.elapsedFlow.value = elapsed
                if (elapsed - lastSettingsAt >= 5_000) {
                    // Live toggles: participant/overlay changes apply to the running
                    // recording within ~5s instead of only at the next start.
                    lastSettingsAt = elapsed
                    val snap = app.settings.snapshot()
                    participantEnabledSetting = snap.participantEnabled
                    if (!snap.participantEnabled) {
                        summonArmed = false
                        synchronized(summonBuffer) { summonBuffer.clear() }
                    }
                    if (!snap.overlayEnabled) {
                        overlayDismissed = false
                        if (overlayStarted) {
                            ParticipantOverlayService.setStopListener(null)
                            ParticipantOverlayService.stop(applicationContext)
                            overlayStarted = false
                        }
                    } else if (!paused && !overlayStarted && !overlayDismissed &&
                        Settings.canDrawOverlays(this@RecordingService)
                    ) {
                        ParticipantOverlayService.setStopListener { userClosed ->
                            overlayStarted = false
                            if (userClosed) overlayDismissed = true
                        }
                        overlayStarted = ParticipantOverlayService.start(applicationContext)
                        if (!overlayStarted) ParticipantOverlayService.setStopListener(null)
                    }
                }
                if (participantEnabledSetting && summonArmed &&
                    elapsed - summonArmedAtMs > 10_000
                ) {
                    scheduleParticipantTurn()
                }
                if (elapsed - lastFlushAt >= 15_000) {
                    lastFlushAt = elapsed
                    flushToDb()
                }
                if (elapsed - lastNotifyAt >= 5_000) {
                    lastNotifyAt = elapsed
                    updateNotification()
                }
                delay(if (paused) 2_000 else 500)
            }
        }
    }

    private fun acquireWakeLock() {
        runCatching {
            val previous = synchronized(lifecycleLock) { wakeLock.also { wakeLock = null } }
            runCatching { previous?.takeIf { it.isHeld }?.release() }
            val lock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MeetingNotes:recording")
                .apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
            synchronized(lifecycleLock) {
                if (recording && !paused) {
                    wakeLock = lock
                } else {
                    runCatching { lock.takeIf { it.isHeld }?.release() }
                }
            }
        }
    }

    private fun releaseWakeLock() {
        val lock = synchronized(lifecycleLock) { wakeLock.also { wakeLock = null } }
        runCatching { lock?.takeIf { it.isHeld }?.release() }
    }

    // ---- Live AI participant ---------------------------------------------------

    /** Wake-by-name detection on final transcript segments only (never partials,
     *  so partial hypotheses never arm early or double-append the trigger phrase). */
    private fun detectSummon(text: String) {
        if (!participantEnabledSetting || !recording || paused) return
        val now = elapsedMs()
        if (now < summonCooldownUntilMs) return
        if (summonArmed) {
            synchronized(summonBuffer) { summonBuffer.append(text).append(' ') }
            return
        }
        val match = SUMMON_NAME_REGEX.find(text) ?: return
        summonArmed = true
        summonArmedAtMs = now
        val after = text.substring(match.range.last + 1).trim()
            .trimStart(',', ':', '-', '\u2014').trim()
        if (after.isNotEmpty()) {
            synchronized(summonBuffer) { summonBuffer.append(after).append(' ') }
        }
    }

    /** Debounced trigger: merges segment bursts, never overlaps calls. */
    private fun scheduleParticipantTurn() {
        if (!participantEnabledSetting || !recording || paused) return
        if (elapsedMs() < participantBackoffUntilMs) return
        participantPending = true
        if (participantJob?.isActive == true) return
        participantJob = scope.launch(participantDispatcher) {
            while (recording) {
                val shouldRun: Boolean
                synchronized(this@RecordingService) {
                    shouldRun = participantPending
                    participantPending = false
                }
                if (!shouldRun) break
                delay(if (summonArmed) 2_500 else 1_200) // merge bursts; longer merge while summoned
                runParticipantTurn()
            }
        }
    }

    private suspend fun runParticipantTurn() {
        val turnToken = sessionToken
        val turnMeetingId = meetingId
        if (!recording || paused || turnMeetingId < 0) return
        val settings = app.settings.snapshot()
        if (!settings.participantEnabled) return
        if (settings.provider != LlmProvider.OPENCODE_GO) return
        if (app.apiKeyStore.get().isBlank()) return

        val allTranscript = synchronized(segmentsBuffer) {
            segmentsBuffer.joinToString("\n") { it.text }
        }
        if (allTranscript.isBlank()) return
        // Full-meeting context: short meetings go verbatim; long ones send the
        // opening verbatim plus the recent tail, with every earlier Galadriel
        // point summarized in contextSummary below (beginning no longer drops out).
        val transcriptContext = if (allTranscript.length <= 8_000) allTranscript else
            allTranscript.take(1_500) +
                "\n[... middle of the meeting omitted from the raw transcript; " +
                "everything important from it is in the rolling summary above ...]\n" +
                allTranscript.takeLast(6_000)

        val summonQuestion = synchronized(summonBuffer) { summonBuffer.toString().trim() }
        val effectiveSummon = summonArmed && summonQuestion.isNotBlank()
        if (summonArmed && !effectiveSummon) {
            // Name was mentioned but no question followed: disarm, take a normal turn.
            summonArmed = false
            synchronized(summonBuffer) { summonBuffer.clear() }
        }

        val stateNow = RecordingState.flow.value
        val previousBodies = stateNow.participantEvents.map { it.body }
        val summarizer = buildSummarizer(app, settings.provider, settings.baseUrl, settings.model, settings.webSearchEnabled)

        RecordingState.flow.update { it.copy(participantThinking = true) }
        // Rolling summary of ALL earlier contributions (titles), head+tail capped —
        // previously only the last 20 events, so early-meeting context was lost.
        val digest = stateNow.participantEvents
            .joinToString("\n") { "[${it.kind}] ${it.title ?: it.body.take(90)}" }
        val contextSummary = digest.takeIf { it.isNotBlank() }?.let { joined ->
            if (joined.length <= 4_500) joined
            else joined.take(1_800) + "\n[...]\n" + joined.takeLast(2_700)
        }
        val result = try {
            summarizer.participantTurn(
                recentTranscript = if (effectiveSummon)
                    "$summonQuestion\n\nRecent conversation:\n$transcriptContext" else transcriptContext,
                contextSummaryMarkdown = contextSummary,
                previousEventBodies = previousBodies,
                summonedQuestion = if (effectiveSummon) summonQuestion else null,
            )
        } finally {
            RecordingState.flow.update { it.copy(participantThinking = false) }
        }
        // Pause/stop cancels participantJob; cancellation can race the final write.
        if (sessionToken != turnToken || !recording || paused) return
        if (effectiveSummon) {
            summonArmed = false
            synchronized(summonBuffer) { summonBuffer.clear() }
            // Echo guard: her spoken answer contains her name/context — don't re-trigger.
            summonCooldownUntilMs = elapsedMs() + 12_000
        }

        result.fold(
            onSuccess = { contributions ->
                if (sessionToken != turnToken || !recording || paused || meetingId != turnMeetingId) {
                    return@fold
                }
                participantBackoffUntilMs = 0
                val fresh = contributions.filter { c ->
                    val normalized = c.body.trim().lowercase()
                    synchronized(seenBodies) {
                        if (normalized in seenBodies) false else { seenBodies += normalized; true }
                    }
                }
                if (fresh.isEmpty()) return@fold
                val offset = elapsedMs()
                // Allocate participant sequence numbers atomically with bookmarks,
                // which can arrive on a different thread while this turn finishes.
                val entities = synchronized(this@RecordingService) {
                    fresh.mapIndexed { idx, c ->
                        ParticipantEventEntity(
                            meetingId = turnMeetingId,
                            seq = participantSeq + idx,
                            offsetMs = offset,
                            kind = c.kind,
                            title = c.title,
                            body = c.body,
                            answer = c.answer,
                            searchQuery = c.searchQuery,
                            searchSourcesJson = SearchSourcesCodec.encode(c.searchSources),
                            createdAt = System.currentTimeMillis(),
                        )
                    }.also { participantSeq += it.size }
                }
                app.database.meetingDao().insertParticipantEvents(entities)
                if (sessionToken != turnToken || !recording) return@fold
                val live = entities.map {
                    LiveParticipantEvent(
                        it.kind, it.title, it.body, it.answer, it.offsetMs, it.searchQuery,
                        SearchSourcesCodec.decode(it.searchSourcesJson),
                    )
                }
                RecordingState.flow.update { it.copy(participantEvents = it.participantEvents + live) }
                if (settings.ttsEnabled || effectiveSummon) {
                    val speaker = ttsSpeaker ?: TtsSpeaker(applicationContext, settings.sttLanguageTag)
                        .also { ttsSpeaker = it }
                    fresh.filter { it.kind == "QUESTION" && !it.answer.isNullOrBlank() }
                        .forEach { event -> event.answer?.let(speaker::speak) }
                }
            },
            onFailure = { error ->
                participantBackoffUntilMs = elapsedMs() + 30_000
                RecordingState.flow.update {
                    it.copy(error = "Galadriel: ${error.message}")
                }
            },
        )
    }

    /**
     * Appends one finalized segment to durable/UI state. Full transcript list
     * snapshots are throttled: copying the entire growing list on every segment
     * made long meetings progressively slower (O(n²) work on the decode path).
     * Pause/stop/finalizing always publishes the latest complete snapshot.
     */
    private fun recordSegment(segment: LiveSegment) {
        wordCount += WHITESPACE_REGEX.split(segment.text.trim()).count { it.isNotEmpty() }
        synchronized(segmentsBuffer) { segmentsBuffer.add(segment) }
        val shouldPublish = !recording || flushDuringPause ||
            segment.endMs - lastSegmentsEmitMs >= SEGMENTS_UI_INTERVAL_MS
        val snapshot = if (shouldPublish) {
            synchronized(segmentsBuffer) { segmentsBuffer.toList() }
        } else {
            null
        }
        if (snapshot != null) lastSegmentsEmitMs = segment.endMs
        RecordingState.flow.update {
            it.copy(
                partialText = "",
                segments = snapshot ?: it.segments,
            )
        }
    }

    private suspend fun flushToDb() {
        flushToDbFor(meetingId)
    }

    private suspend fun flushToDbFor(targetMeetingId: Long) {
        if (targetMeetingId <= 0) return
        // Serialize flushes; advance the watermark only AFTER durable insertion,
        // so a failed insert is retried by the next flush instead of losing segments.
        flushMutex.withLock {
            val dao = app.database.meetingDao()
            val base: Int
            val toInsert: List<SegmentEntity>
            synchronized(segmentsBuffer) {
                if (flushedCount >= segmentsBuffer.size) return@withLock
                base = flushedCount
                toInsert = segmentsBuffer.drop(flushedCount).mapIndexed { offset, seg ->
                    SegmentEntity(
                        meetingId = targetMeetingId,
                        seq = flushedCount + offset,
                        startMs = seg.startMs,
                        endMs = seg.endMs,
                        text = seg.text,
                    )
                }
            }
            if (toInsert.isNotEmpty()) {
                dao.insertSegments(toInsert)
                synchronized(segmentsBuffer) {
                    flushedCount = maxOf(flushedCount, base + toInsert.size)
                }
            }
        }
    }

    private suspend fun stopRecording() {
        // Serialize with startup and pause/resume/bookmark.
        awaitStartup()
        lifecycleMutex.withLock {
        val claimed = synchronized(lifecycleLock) {
            stopRequested = false
            if (!recording) false else { recording = false; true }
        }
        if (!claimed) return
        if (paused) {
            totalPausedMs += SystemClock.elapsedRealtime() - pauseStartedRealtimeMs
            paused = false
        }
        pausedByFocusLoss = false
        val stoppingToken = synchronized(lifecycleLock) { sessionToken }
        val stoppingMeetingId = meetingId
        participantPending = false
        participantJob?.cancel()
        tickerJob?.cancel()
        ParticipantOverlayService.setStopListener(null)
        overlayStarted = false
        overlayDismissed = false
        val duration = elapsedMs()

        // Instant UI feedback while foreground notification stays alive through durable DB/audio flush.
        RecordingState.levelFlow.value = 0f
        RecordingState.elapsedFlow.value = 0L
        RecordingState.flow.update {
            it.copy(
                isRecording = false,
                isPaused = false,
                lastMeetingId = stoppingMeetingId,
                meetingId = null,
                partialText = "",
                participantThinking = false,
            )
        }
        releaseWakeLock()
        abandonAudioFocus()
        runCatching { ParticipantOverlayService.stop(applicationContext) }

        finalizing = true
        try {
            // Stop capture and wait for audioThread BEFORE stopping AacRecorder so no writePcm races stop().
            unregisterAudioDeviceCallback()
            stopPlaybackCapture()
            runCatching { audioRecord?.stop(); audioRecord?.release() }
            audioRecord = null
            audioThread?.join(1_500)
            audioThread = null
            runCatching { engine?.stop() }
            engine = null
            runCatching { aacRecorder?.stop() }
            val recordedFile = aacRecorder?.resultFile()
            val recorderError = aacRecorder?.errorMessage
            aacRecorder = null

            flushToDbFor(stoppingMeetingId)
            val dao = app.database.meetingDao()
            val meeting = dao.getById(stoppingMeetingId)
            var recordedMeeting: MeetingEntity? = null
            if (meeting != null) {
                recordedMeeting = meeting.copy(
                    endedAt = System.currentTimeMillis(),
                    durationMs = duration,
                    audioPath = recordedFile?.absolutePath,
                    status = "RECORDED",
                )
                dao.update(recordedMeeting)
            }
            if (recorderError != null) {
                RecordingState.flow.update {
                    it.copy(
                        error = if (recordedFile != null)
                            "Audio encoder failed ($recorderError) — saved as WAV instead"
                        else "Audio recording failed: $recorderError",
                    )
                }
            }
            runCatching { ttsSpeaker?.shutdown() }
            ttsSpeaker = null

            // Final minutes in background (only when a cloud provider is configured with an API key).
            val settings = app.settings.snapshot()
            val hasKey = app.apiKeyStore.get().isNotBlank()
            val transcriptBlank = synchronized(segmentsBuffer) { segmentsBuffer.isEmpty() }
            if (!transcriptBlank && settings.provider == LlmProvider.OPENCODE_GO) {
                if (hasKey) {
                    val base = recordedMeeting ?: dao.getById(stoppingMeetingId)
                    if (base != null) dao.update(base.copy(status = "SUMMARIZING"))
                    enqueueFinalSummary(applicationContext, stoppingMeetingId, requireNetwork = true)
                } else {
                    RecordingState.flow.update {
                        it.copy(
                            statusMessage = "Transcript saved — add an API key in Settings to generate AI minutes",
                        )
                    }
                }
            }

            // Durable post-stop speaker identification via WorkManager (ExistingWorkPolicy.KEEP).
            if (recordedFile != null && runCatching { app.diarisationModels.isReady() }.getOrDefault(false)) {
                DiarisationWorker.enqueue(applicationContext, stoppingMeetingId)
            }
            LastMeetingWidget.updateAll(applicationContext)
        } finally {
            finalizing = false
            val stillCurrent = synchronized(lifecycleLock) {
                sessionToken == stoppingToken && !recording && !startInProgress
            }
            if (stillCurrent) {
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
        }
        }
    }

    // ---- Notification plumbing -------------------------------------------------

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "Shows while a meeting is being recorded" }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic_notification)
            .setContentTitle("Recording meeting")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(R.drawable.ic_stop_notification, "Stop", stopIntent)
            .build()
    }

    private fun startForegroundWithNotification(
        text: String,
        includePlaybackType: Boolean = playbackRecorder != null ||
            (PlaybackCaptureHolder.hasConsent() &&
                PlaybackCaptureHolder.headsetOutputConnected(applicationContext)),
    ) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            // Android 14+ requires the mediaProjection type declared up front when
            // this session will use playback capture.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && includePlaybackType) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(NOTIF_ID, notification, type)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateNotification() {
        val state = RecordingState.flow.value
        val elapsed = elapsedMs()
        val minutes = elapsed / 60_000
        val seconds = (elapsed % 60_000) / 1000
        val words = wordCount
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val prefix = if (state.isPaused) "Paused · " else ""
        manager.notify(NOTIF_ID, buildNotification("$prefix$minutes:${seconds.toString().padStart(2, '0')} · $words words"))
    }

    companion object {
        private const val CHANNEL_ID = "recording"
        private const val NOTIF_ID = 42
        private const val MIN_FREE_STORAGE_BYTES = 20L * 1024L * 1024L
        private const val LEVEL_THROTTLE_MS = 60L
        private const val SEGMENTS_UI_INTERVAL_MS = 500L
        private const val AUTO_LANGUAGE_PROBE_MS = 4_000L
        private const val AUTO_LANGUAGE_PROBE_MAX_WAIT_MS = 12_000L
        private const val SPEECH_PROBE_RMS_THRESHOLD = 0.004f
        internal const val MAX_RECORDING_DURATION_MS = 4 * 60 * 60 * 1000L
        internal const val MAX_PAUSED_DURATION_MS = 30 * 60 * 1000L
        internal const val WAKE_LOCK_TIMEOUT_MS = MAX_RECORDING_DURATION_MS + 5 * 60 * 1000L

        internal fun checkAutoStopReason(
            elapsedMs: Long,
            paused: Boolean,
            pausedElapsedMs: Long,
        ): String? = when {
            paused && pausedElapsedMs >= MAX_PAUSED_DURATION_MS ->
                "Recording auto-stopped after being paused for 30 minutes"
            !paused && elapsedMs >= MAX_RECORDING_DURATION_MS ->
                "Recording auto-stopped at the 4-hour safety limit"
            else -> null
        }

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val KEYWORD_REGEX = Regex("[a-z0-9']+")
        private val SUMMON_NAME_REGEX = Regex("(?i)\\bgaladri(?:el|al)\\b")

        const val ACTION_STOP = "com.meetingnotes.app.action.STOP_RECORDING"
        const val ACTION_PAUSE = "com.meetingnotes.app.action.PAUSE_RECORDING"
        const val ACTION_RESUME = "com.meetingnotes.app.action.RESUME_RECORDING"
        const val ACTION_BOOKMARK = "com.meetingnotes.app.action.BOOKMARK_RECORDING"

        fun start(context: Context) {
            val intent = Intent(context, RecordingService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, RecordingService::class.java).setAction(ACTION_PAUSE)
                )
            }
        }

        fun bookmark(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, RecordingService::class.java).setAction(ACTION_BOOKMARK)
                )
            }
        }

        fun resume(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, RecordingService::class.java).setAction(ACTION_RESUME)
                )
            }
        }

        fun stop(context: Context) {
            // ACTION_STOP (not stopService) so the service flushes, saves audio and enqueues minutes.
            runCatching {
                context.startService(
                    Intent(context, RecordingService::class.java).setAction(ACTION_STOP)
                )
            }
        }
    }
}
