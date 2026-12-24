package com.meetingnotes.app.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Process
import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Meeting audio writer with a guarantee: PCM is ALWAYS written to WAV first-class
 * (plain file I/O on the capture thread), and AAC (.m4a) encoding runs alongside
 * as a compression bonus. The AAC file is only used when the encoder+muxer
 * finished cleanly; on any failure the WAV is kept — nothing is ever deleted
 * before a valid replacement exists.
 */
class AacRecorder(
    dir: File,
    baseName: String,
    private val onWriteError: ((Throwable) -> Unit)? = null,
) {
    private val m4aFile = File(dir, "$baseName.m4a")
    private val wavFile = File(dir, "$baseName.wav")

    // Bounded: if AAC encoding falls behind, drop AAC chunks (WAV is the guarantee),
    // never grow memory without bound during a long meeting.
    private val queue = LinkedBlockingQueue<ByteArray>(200)
    private val wavLock = Any()
    @Volatile private var accepting = false
    @Volatile private var wavWriteFailed = false
    @Volatile private var encoderFailed = false
    @Volatile private var encoderClean = false
    private val writeErrorNotified = AtomicBoolean(false)
    private var thread: Thread? = null
    private var wavOut: BufferedOutputStream? = null
    private val wavBytes = AtomicLong(0)

    var errorMessage: String? = null
        private set

    fun start() {
        synchronized(wavLock) {
            accepting = true
            wavWriteFailed = false
            val fos = BufferedOutputStream(FileOutputStream(wavFile), 32 * 1024)
            fos.write(WavUtil.wavHeaderBytes(0))
            wavOut = fos
        }
        thread = Thread({ runEncoder() }, "aac-encoder").apply { isDaemon = true; start() }
    }

    /** Called on the capture thread only. WAV write is cheap buffered I/O. */
    fun writePcm(samples: ShortArray) {
        if (!accepting || samples.isEmpty()) return
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            bytes[i * 2] = (samples[i].toInt() and 0xFF).toByte()
            bytes[i * 2 + 1] = ((samples[i].toInt() shr 8) and 0xFF).toByte()
        }
        var shouldQueue = false
        synchronized(wavLock) {
            if (!accepting) return
            shouldQueue = true
            if (!wavWriteFailed) {
                try {
                    wavOut?.write(bytes)
                    wavBytes.addAndGet(bytes.size.toLong())
                } catch (t: Throwable) {
                    wavWriteFailed = true
                    if (errorMessage == null) {
                        errorMessage = "WAV write failed: ${t.message ?: t.javaClass.simpleName}"
                    }
                    Log.e(TAG, "WAV write failed", t)
                    runCatching { wavOut?.close() }
                    wavOut = null
                    if (writeErrorNotified.compareAndSet(false, true)) {
                        onWriteError?.invoke(t)
                    }
                }
            }
        }
        if (shouldQueue) {
            queue.offer(bytes) // false when full: AAC chunk dropped, WAV (written above) is kept
        }
    }

    fun stop() {
        synchronized(wavLock) {
            accepting = false
        }
        thread?.join(3_000)
        if (thread?.isAlive == true) {
            // Encoder did not finish: not clean, so resultFile() must keep the WAV.
            if (errorMessage == null) errorMessage = "AAC encoder did not finish in time"
            Log.w(TAG, "AAC encoder thread still alive after join timeout; keeping WAV")
        }
        thread = null
        synchronized(wavLock) {
            runCatching {
                wavOut?.flush()
                wavOut?.close()
            }.onFailure { t ->
                if (errorMessage == null) {
                    errorMessage = "WAV close failed: ${t.message ?: t.javaClass.simpleName}"
                }
                Log.e(TAG, "WAV close failed", t)
            }
            wavOut = null
        }
        // Patch the WAV header with the real data size.
        runCatching {
            if (wavFile.exists() && wavFile.length() > WavUtil.HEADER_BYTES) {
                RandomAccessFile(wavFile, "rw").use {
                    it.write(WavUtil.wavHeaderBytes(wavBytes.get()))
                }
            }
        }.onFailure { t ->
            Log.w(TAG, "WAV header patch failed", t)
        }
        if (encoderFailed) {
            Log.w(TAG, "AAC path failed ($errorMessage); keeping WAV")
        }
    }

    /**
     * The file to keep for this meeting. Prefers a cleanly-finished AAC;
     * otherwise the WAV (and cleans up the unusable sibling).
     */
    fun resultFile(): File? {
        val hasWav = wavFile.exists() && wavFile.length() > WavUtil.HEADER_BYTES
        val hasM4a = m4aFile.exists() && m4aFile.length() > 1_000
        return when {
            encoderClean && hasM4a -> {
                runCatching { wavFile.delete() }
                m4aFile
            }
            hasWav -> {
                if (!encoderClean) runCatching { m4aFile.delete() }
                wavFile
            }
            hasM4a -> m4aFile
            else -> null
        }
    }

    private fun runEncoder() {
        // AAC is only a compression bonus (WAV is guaranteed). Keep it from
        // competing with the real-time mic and Sherpa decode threads on phones.
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST) }
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 16000, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 48_000)
            }
            val localCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec = localCodec
            localCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            localCodec.start()
            val localMuxer = MediaMuxer(m4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = localMuxer

            var trackIndex = -1
            var presentationTimeUs = 0L
            val info = MediaCodec.BufferInfo()

            fun drainOutput(endOfStream: Boolean): Boolean {
                var eosSeenLocal = false
                while (true) {
                    val outIndex = localCodec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                    if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxerStarted) {
                            // Some devices' muxers reject csd-* keys: rebuild a clean track format.
                            val cleanFormat = MediaFormat().apply {
                                setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_AUDIO_AAC)
                                setInteger(MediaFormat.KEY_SAMPLE_RATE, 16000)
                                setInteger(MediaFormat.KEY_CHANNEL_COUNT, 1)
                                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                                setInteger(MediaFormat.KEY_BIT_RATE, 48_000)
                            }
                            trackIndex = localMuxer.addTrack(cleanFormat)
                            localMuxer.start()
                            muxerStarted = true
                        }
                        continue
                    }
                    if (outIndex < 0) break
                    val outBuffer = localCodec.getOutputBuffer(outIndex)
                    if (outBuffer != null && info.size > 0 && muxerStarted) {
                        outBuffer.position(info.offset)
                        outBuffer.limit(info.offset + info.size)
                        localMuxer.writeSampleData(trackIndex, outBuffer, info)
                    }
                    localCodec.releaseOutputBuffer(outIndex, false)
                    if (endOfStream && (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        eosSeenLocal = true
                        break
                    }
                }
                return eosSeenLocal
            }

            // Poll-first loop: never dequeue an input buffer before having data for it
            // (a dequeued input buffer cannot be returned to the codec, so the old
            // dequeue-then-poll order permanently lost buffers when poll returned null).
            var carry = ByteArray(0)
            while (accepting || queue.isNotEmpty() || carry.isNotEmpty()) {
                if (carry.isEmpty()) {
                    val chunk = queue.poll(50, TimeUnit.MILLISECONDS)
                    if (chunk != null) {
                        carry = chunk
                    } else {
                        drainOutput(false)
                        continue
                    }
                }
                val inputIndex = localCodec.dequeueInputBuffer(10_000)
                if (inputIndex < 0) {
                    drainOutput(false)
                    continue
                }
                val inBuffer = localCodec.getInputBuffer(inputIndex)
                if (inBuffer == null) {
                    drainOutput(false)
                    continue
                }
                inBuffer.clear()
                val toCopy = minOf(carry.size, inBuffer.remaining())
                if (toCopy > 0) {
                    inBuffer.put(carry, 0, toCopy)
                    localCodec.queueInputBuffer(inputIndex, 0, toCopy, presentationTimeUs, 0)
                    presentationTimeUs += (toCopy / 2) * 1_000_000L / 16000
                    carry = if (toCopy < carry.size) carry.copyOfRange(toCopy, carry.size) else ByteArray(0)
                } else {
                    localCodec.queueInputBuffer(inputIndex, 0, 0, presentationTimeUs, 0)
                }
                drainOutput(false)
            }
            var eosQueued = false
            val eosIndex = localCodec.dequeueInputBuffer(10_000)
            if (eosIndex >= 0) {
                localCodec.queueInputBuffer(
                    eosIndex, 0, 0, presentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                eosQueued = true
            }
            val eosSeen = drainOutput(true)
            runCatching { localCodec.stop() }
            // Clean only on a fully confirmed finish; anything less keeps the WAV.
            if (muxerStarted && eosQueued && eosSeen && carry.isEmpty()) {
                localMuxer.stop()
                encoderClean = true
            }
        } catch (t: Throwable) {
            encoderFailed = true
            if (errorMessage == null) {
                errorMessage = t.message ?: t.javaClass.simpleName
            }
            Log.e(TAG, "AAC encoder failed; WAV capture continues regardless", t)
        } finally {
            runCatching { codec?.release() }
            runCatching { muxer?.release() }
        }
    }

    private companion object {
        const val TAG = "AacRecorder"
    }
}
