package com.meetingnotes.app.audio

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Utilities for 16 kHz / 16-bit / mono RIFF/WAVE headers and validation.
 */
object WavUtil {
    const val HEADER_BYTES = 44
    const val DEFAULT_SAMPLE_RATE = 16_000
    const val DEFAULT_CHANNELS = 1
    const val DEFAULT_BITS_PER_SAMPLE = 16
    const val BYTES_PER_MS_16K_MONO_16BIT = 32L

    fun wavHeaderBytes(
        dataSize: Long,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        channels: Int = DEFAULT_CHANNELS,
        bitsPerSample: Int = DEFAULT_BITS_PER_SAMPLE,
    ): ByteArray {
        val safeDataSize = dataSize.coerceAtLeast(0L)
        val byteRate = sampleRate.toLong() * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val out = ByteArrayOutputStream(HEADER_BYTES)

        fun u32(v: Long) {
            out.write((v and 0xFF).toInt())
            out.write(((v shr 8) and 0xFF).toInt())
            out.write(((v shr 16) and 0xFF).toInt())
            out.write(((v shr 24) and 0xFF).toInt())
        }

        fun u16(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }

        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        u32(36L + safeDataSize)
        out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        u32(16L) // PCM fmt chunk size
        u16(1) // AudioFormat = 1 (PCM)
        u16(channels)
        u32(sampleRate.toLong())
        u32(byteRate)
        u16(blockAlign)
        u16(bitsPerSample)
        out.write("data".toByteArray(Charsets.US_ASCII))
        u32(safeDataSize)
        return out.toByteArray()
    }

    /**
     * Validates a RIFF/WAVE file as 16 kHz, mono, 16-bit PCM and returns the
     * byte length of its `data` payload (or null if invalid/empty/corrupt).
     */
    fun readWavDataSizeIfValid(file: File): Long? = readWavDataRangeIfValid(file)?.second

    /**
     * Returns `(dataOffsetBytes, dataSizeBytes)` for a valid 16 kHz mono 16-bit PCM
     * WAV file, or null if the file is missing, malformed, or uses a different format.
     */
    fun readWavDataRangeIfValid(file: File): Pair<Long, Long>? {
        if (!file.exists() || !file.isFile) return null
        val fileLen = file.length()
        if (fileLen <= HEADER_BYTES) return null

        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val riffHeader = ByteArray(12)
                raf.readFully(riffHeader)
                if (String(riffHeader, 0, 4, Charsets.US_ASCII) != "RIFF") return@use null
                if (String(riffHeader, 8, 4, Charsets.US_ASCII) != "WAVE") return@use null

                var fmtValid = false
                var dataOffset = -1L
                var dataSize = -1L
                val chunkHeader = ByteArray(8)
                var pos = 12L

                while (pos + 8L <= fileLen) {
                    raf.seek(pos)
                    raf.readFully(chunkHeader)
                    val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                    val chunkSize = readU32LE(chunkHeader, 4)
                    val payloadPos = pos + 8L
                    if (chunkSize < 0 || payloadPos + chunkSize > fileLen) return@use null

                    if (id == "fmt ") {
                        if (chunkSize < 16L) return@use null
                        val fmt = ByteArray(16)
                        raf.readFully(fmt)
                        val audioFormat = readU16LE(fmt, 0)
                        val channels = readU16LE(fmt, 2)
                        val sampleRate = readU32LE(fmt, 4)
                        val bitsPerSample = readU16LE(fmt, 14)
                        if (audioFormat != 1 || channels != DEFAULT_CHANNELS ||
                            sampleRate != DEFAULT_SAMPLE_RATE.toLong() || bitsPerSample != DEFAULT_BITS_PER_SAMPLE
                        ) {
                            return@use null
                        }
                        fmtValid = true
                    } else if (id == "data" && dataOffset < 0L) {
                        dataOffset = payloadPos
                        dataSize = chunkSize
                    }

                    if (fmtValid && dataOffset >= 0L) break

                    // RIFF chunks are word-aligned (padded to even byte boundary)
                    val paddedSize = chunkSize + (chunkSize and 1L)
                    pos = payloadPos + paddedSize
                }

                if (!fmtValid || dataOffset < 0 || dataSize <= 0L || dataSize % 2L != 0L) {
                    return@use null
                }
                if (dataOffset + dataSize > fileLen) return@use null
                dataOffset to dataSize
            }
        }.getOrNull()
    }

    fun wavDurationMs(dataSizeBytes: Long): Long =
        dataSizeBytes.coerceAtLeast(0L) / BYTES_PER_MS_16K_MONO_16BIT

    private fun readU16LE(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

    private fun readU32LE(buf: ByteArray, offset: Int): Long =
        (buf[offset].toLong() and 0xFFL) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 24)
}
