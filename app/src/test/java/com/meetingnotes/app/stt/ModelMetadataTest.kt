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
            val names = model.fileNames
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
    fun parakeetUsesNemoTransducerModelType() {
        assertEquals("nemo_transducer", PARAKEET_MODEL_TYPE)
    }

    @Test
    fun parakeetEncoderHashMatchesUpstreamLfsOid() {
        assertEquals(
            "928beda4b0aeebed5f577a60d7047a798228073fc3d32782ed3e7526f5760353",
            ModelManager.EXPECTED_SHA256.getValue(SttModel.PARAKEET).getValue("encoder.int8.onnx"),
        )
    }

    @Test
    fun indianModelsAreIndicConformerHindiAndGujarati() {
        val hindi = SttModel.HINDI
        val gujarati = SttModel.GUJARATI
        assertEquals(SttModelKind.OFFLINE_CTC, hindi.kind)
        assertEquals(SttModelKind.OFFLINE_CTC, gujarati.kind)
        assertEquals("model.int8.onnx", hindi.singleModelFile)
        assertEquals("model.int8.onnx", gujarati.singleModelFile)
        assertEquals(listOf("model.int8.onnx", "tokens.txt"), hindi.fileNames)
        assertEquals(listOf("model.int8.onnx", "tokens.txt"), gujarati.fileNames)
        assertTrue(hindi.label.contains("IndicConformer"))
        assertTrue(gujarati.label.contains("IndicConformer"))
        assertTrue(hindi.baseUrl.contains("/hi/"))
        assertTrue(gujarati.baseUrl.contains("/gu/"))
        assertTrue(hindi.tokensUrl.endsWith("/tokens.txt"))
        assertTrue(gujarati.tokensUrl.endsWith("/tokens.txt"))
    }

    @Test
    fun totalExpectedSizesAreOrderedByModelWeight() {
        val sizes = SttModel.entries.associateWith { ModelManager.EXPECTED_SIZES[it]!!.values.sum() }
        assertTrue(sizes.getValue(SttModel.ZIPFORMER) < sizes.getValue(SttModel.HINDI))
        assertTrue(sizes.getValue(SttModel.ZIPFORMER) < sizes.getValue(SttModel.GUJARATI))
        assertTrue(sizes.getValue(SttModel.HINDI) < sizes.getValue(SttModel.MULTI))
        assertTrue(sizes.getValue(SttModel.GUJARATI) < sizes.getValue(SttModel.MULTI))
        assertTrue(sizes.getValue(SttModel.MULTI) < sizes.getValue(SttModel.PARAKEET))
    }
}
