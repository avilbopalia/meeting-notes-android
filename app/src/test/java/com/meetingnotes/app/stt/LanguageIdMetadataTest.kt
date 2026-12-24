package com.meetingnotes.app.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageIdMetadataTest {
    @Test
    fun languageDetectorMetadataIsPinned() {
        val shaRegex = Regex("^[0-9a-f]{64}$")
        assertTrue(LanguageIdModels.ENCODER_SIZE > 0L)
        assertTrue(LanguageIdModels.DECODER_SIZE > 0L)
        assertTrue(shaRegex.matches(LanguageIdModels.ENCODER_SHA256))
        assertTrue(shaRegex.matches(LanguageIdModels.DECODER_SHA256))
        assertTrue(LanguageIdModels.BASE_URL.startsWith("https://"))
        assertEquals("tiny-encoder.int8.onnx", LanguageIdModels.ENCODER_FILE)
        assertEquals("tiny-decoder.int8.onnx", LanguageIdModels.DECODER_FILE)
    }
}
