package com.meetingnotes.app.stt

import com.meetingnotes.app.audio.WavUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DiarisationMathTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    private fun writeLeInt(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeLeShort(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    @Test
    fun wavHeaderBytesBuildsStandard16kMonoPcmHeader() {
        val dataSize = 64_000L
        val header = WavUtil.wavHeaderBytes(dataSize)
        assertEquals(44, header.size)
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVEfmt ", String(header, 8, 8, Charsets.US_ASCII))
        assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))

        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals((36L + dataSize).toInt(), bb.getInt(4))
        assertEquals(16, bb.getInt(16))
        assertEquals(1, bb.getShort(20).toInt())
        assertEquals(1, bb.getShort(22).toInt())
        assertEquals(16_000, bb.getInt(24))
        assertEquals(32_000, bb.getInt(28))
        assertEquals(2, bb.getShort(32).toInt())
        assertEquals(16, bb.getShort(34).toInt())
        assertEquals(dataSize.toInt(), bb.getInt(40))
    }

    @Test
    fun wavDurationMsComputesExactMillisecondsWithout1000xBug() {
        // 16 kHz * 1 channel * 2 bytes/sample = 32 bytes/ms.
        assertEquals(0L, WavUtil.wavDurationMs(0L))
        assertEquals(0L, WavUtil.wavDurationMs(-100L))
        assertEquals(2_000L, WavUtil.wavDurationMs(64_000L))
        assertEquals(1_000_000L, WavUtil.wavDurationMs(32_000_000L))
        assertTrue(WavUtil.wavDurationMs(32_000_000L) < DiarisationRunner.MAX_DURATION_MS)
        assertEquals(DiarisationRunner.MAX_DURATION_MS, WavUtil.wavDurationMs(32L * DiarisationRunner.MAX_DURATION_MS))
    }

    @Test
    fun readWavDataSizeAndRangeAcceptValidAndChunkedWavs() {
        val pcm = ByteArray(640) // 20 ms at 16 kHz mono 16-bit
        val standard = tmp.newFile("valid.wav")
        standard.writeBytes(WavUtil.wavHeaderBytes(pcm.size.toLong()) + pcm)

        assertEquals(44L to 640L, WavUtil.readWavDataRangeIfValid(standard))
        assertEquals(640L, WavUtil.readWavDataSizeIfValid(standard))

        // WAV with an extra JUNK chunk (odd-sized payload padded to even boundary per RIFF spec).
        val junkPayload = ByteArray(3) { 0x55 }
        val fmtChunk = WavUtil.wavHeaderBytes(pcm.size.toLong()).copyOfRange(12, 36)
        val out = ByteArrayOutputStream()
        val riff = ByteArray(12)
        "RIFF".toByteArray(Charsets.US_ASCII).copyInto(riff, 0)
        "WAVE".toByteArray(Charsets.US_ASCII).copyInto(riff, 8)
        out.write(riff)
        out.write("JUNK".toByteArray(Charsets.US_ASCII))
        val junkLen = ByteArray(4).also { writeLeInt(it, 0, junkPayload.size) }
        out.write(junkLen)
        out.write(junkPayload)
        out.write(0) // RIFF word-alignment pad byte
        out.write(fmtChunk)
        out.write("data".toByteArray(Charsets.US_ASCII))
        out.write(ByteArray(4).also { writeLeInt(it, 0, pcm.size) })
        out.write(pcm)

        val bytes = out.toByteArray()
        writeLeInt(bytes, 4, bytes.size - 8)
        val chunked = tmp.newFile("chunked.wav").apply { writeBytes(bytes) }

        val range = WavUtil.readWavDataRangeIfValid(chunked)
        assertNotNull(range)
        assertEquals((bytes.size - pcm.size).toLong() to pcm.size.toLong(), range)
    }

    @Test
    fun readWavRejectsCorruptAndUnsupportedFormats() {
        val missing = File(tmp.root, "does-not-exist.wav")
        assertNull(WavUtil.readWavDataSizeIfValid(missing))

        val tooShort = tmp.newFile("short.wav").apply { writeBytes(ByteArray(44)) }
        assertNull(WavUtil.readWavDataSizeIfValid(tooShort))

        val badMagic = tmp.newFile("bad-magic.wav").apply {
            val bytes = WavUtil.wavHeaderBytes(64L) + ByteArray(64)
            bytes[0] = 'X'.code.toByte()
            writeBytes(bytes)
        }
        assertNull(WavUtil.readWavDataSizeIfValid(badMagic))

        val wrongSampleRate = tmp.newFile("44k.wav").apply {
            writeBytes(WavUtil.wavHeaderBytes(64L, sampleRate = 44_100) + ByteArray(64))
        }
        assertNull(WavUtil.readWavDataSizeIfValid(wrongSampleRate))

        val stereo = tmp.newFile("stereo.wav").apply {
            writeBytes(WavUtil.wavHeaderBytes(64L, channels = 2) + ByteArray(64))
        }
        assertNull(WavUtil.readWavDataSizeIfValid(stereo))

        val nonPcmFloat = tmp.newFile("float.wav").apply {
            val bytes = WavUtil.wavHeaderBytes(64L) + ByteArray(64)
            writeLeShort(bytes, 20, 3) // IEEE float instead of PCM (1)
            writeBytes(bytes)
        }
        assertNull(WavUtil.readWavDataSizeIfValid(nonPcmFloat))

        val truncatedPayload = tmp.newFile("truncated.wav").apply {
            writeBytes(WavUtil.wavHeaderBytes(1_000L) + ByteArray(100))
        }
        assertNull(WavUtil.readWavDataSizeIfValid(truncatedPayload))
    }

    @Test
    fun readWavSamplesDecodesPcmAndRejectsInvalidFiles() {
        val samples = shortArrayOf(0, 16_384, -32_768)
        val pcm = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            writeLeShort(pcm, i * 2, samples[i].toInt())
        }
        val valid = tmp.newFile("samples.wav").apply {
            writeBytes(WavUtil.wavHeaderBytes(pcm.size.toLong()) + pcm)
        }

        val floats = DiarisationRunner.readWavSamples(valid)
        assertEquals(3, floats.size)
        assertEquals(0f, floats[0], 1e-6f)
        assertEquals(0.5f, floats[1], 1e-5f)
        assertEquals(-1f, floats[2], 1e-6f)

        val invalid = tmp.newFile("invalid-rate.wav").apply {
            writeBytes(WavUtil.wavHeaderBytes(64L, sampleRate = 8_000) + ByteArray(64))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DiarisationRunner.readWavSamples(invalid)
        }

        val resampled = DiarisationRunner.resampleLinear(floatArrayOf(0f, 0.5f, 1f, 0.5f, 0f, -0.5f), 48_000, 16_000)
        assertEquals(2, resampled.size)
    }

    @Test
    fun readWavDataRangeSupportsDataChunkBeforeFmtChunk() {
        val pcm = ByteArray(320) // 10 ms at 16 kHz mono 16-bit
        val fmtChunk = WavUtil.wavHeaderBytes(pcm.size.toLong()).copyOfRange(12, 36)
        val out = ByteArrayOutputStream()
        val riff = ByteArray(12)
        "RIFF".toByteArray(Charsets.US_ASCII).copyInto(riff, 0)
        "WAVE".toByteArray(Charsets.US_ASCII).copyInto(riff, 8)
        out.write(riff)
        // Place "data" chunk BEFORE "fmt " chunk
        out.write("data".toByteArray(Charsets.US_ASCII))
        out.write(ByteArray(4).also { writeLeInt(it, 0, pcm.size) })
        val expectedDataOffset = out.size().toLong()
        out.write(pcm)
        out.write(fmtChunk)

        val bytes = out.toByteArray()
        writeLeInt(bytes, 4, bytes.size - 8)
        val dataFirst = tmp.newFile("data-before-fmt.wav").apply { writeBytes(bytes) }

        val range = WavUtil.readWavDataRangeIfValid(dataFirst)
        assertNotNull(range)
        assertEquals(expectedDataOffset to pcm.size.toLong(), range)
    }
}
