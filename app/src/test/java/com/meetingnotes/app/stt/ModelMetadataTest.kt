package com.meetingnotes.app.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelMetadataTest {
    private val shaRegex = Regex("^[0-9a-f]{64}$")

    @Test
    fun everySttModelFileHasPinnedSizeAndSha256() {
        for (model in SttModel.entries) {
            val names = listOf(model.encoderFile, model.decoderFile, model.joinerFile, model.tokensFile)
            val sizes = ModelManager.EXPECTED_SIZES[model]
            val hashes = ModelManager.EXPECTED_SHA256[model]
            assertTrue("missing sizes for $model", sizes != null)
            assertTrue("missing hashes for $model", hashes != null)
            assertEquals("size map keys for $model", names.toSet(), sizes!!.keys)
            assertEquals("hash map keys for $model", names.toSet(), hashes!!.keys)
            for (name in names) {
                assertTrue("$model/$name size must be positive", sizes[name]!! > 0L)
                assertTrue("$model/$name sha must be 64 hex chars", shaRegex.matches(hashes[name]!!))
            }
        }
    }

    @Test
    fun multiDecoderUsesUpstreamFp32Filename() {
        val multi = SttModel.MULTI
        assertFalse(multi.decoderFile.endsWith(".int8.onnx"))
        assertEquals("decoder-epoch-75-avg-11-chunk-16-left-128.onnx", multi.decoderFile)
        assertTrue(ModelManager.EXPECTED_SIZES[multi]!!.containsKey(multi.decoderFile))
        assertTrue(ModelManager.EXPECTED_SHA256[multi]!!.containsKey(multi.decoderFile))
    }

    @Test
    fun totalExpectedSizesAreOrderedByModelWeight() {
        assertTrue(
            ModelManager.EXPECTED_SIZES[SttModel.ZIPFORMER]!!.values.sum() <
                ModelManager.EXPECTED_SIZES[SttModel.KOREAN]!!.values.sum()
        )
        assertTrue(
            ModelManager.EXPECTED_SIZES[SttModel.KOREAN]!!.values.sum() <
                ModelManager.EXPECTED_SIZES[SttModel.PARAKEET]!!.values.sum()
        )
    }
}
