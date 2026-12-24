package com.meetingnotes.app.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelSelectorTest {
    private val allDownloaded = SttModel.entries.toSet()

    @Test
    fun englishPrefersAccurateParakeetWhenDownloaded() {
        assertEquals(
            SttModel.PARAKEET,
            SttModelSelector.pickForLanguage("en-US", allDownloaded, SttModel.MULTI),
        )
        assertEquals(
            SttModel.ZIPFORMER,
            SttModelSelector.pickForLanguage("en-US", setOf(SttModel.ZIPFORMER, SttModel.MULTI), SttModel.MULTI),
        )
    }

    @Test
    fun hindiAndUrduConfusionPickIndicConformerHindi() {
        assertEquals(
            SttModel.HINDI,
            SttModelSelector.pickForLanguage("hi", allDownloaded, SttModel.ZIPFORMER),
        )
        assertEquals(
            SttModel.HINDI,
            SttModelSelector.pickForLanguage("ur", allDownloaded, SttModel.ZIPFORMER),
        )
    }

    @Test
    fun gujaratiPicksIndicConformerGujarati() {
        assertEquals(
            SttModel.GUJARATI,
            SttModelSelector.pickForLanguage("gu-IN", allDownloaded, SttModel.ZIPFORMER),
        )
    }

    @Test
    fun multiLanguagesPreferStreamingMultiModel() {
        assertEquals(
            SttModel.MULTI,
            SttModelSelector.pickForLanguage("ja", allDownloaded, SttModel.ZIPFORMER),
        )
        assertEquals(
            SttModel.MULTI,
            SttModelSelector.pickForLanguage("zh", allDownloaded, SttModel.ZIPFORMER),
        )
    }

    @Test
    fun unsupportedLanguageUsesSelectedFallback() {
        assertEquals(
            SttModel.ZIPFORMER,
            SttModelSelector.pickForLanguage("ko", allDownloaded, SttModel.ZIPFORMER),
        )
    }

    @Test
    fun missingPreferredModelUsesDownloadedFallback() {
        assertEquals(
            SttModel.PARAKEET,
            SttModelSelector.pickForLanguage("en", setOf(SttModel.PARAKEET), SttModel.ZIPFORMER),
        )
    }

    @Test
    fun noDownloadedModelsReturnsNull() {
        assertNull(SttModelSelector.pickForLanguage("en", emptySet(), SttModel.ZIPFORMER))
    }

    @Test
    fun noDetectedLanguageUsesSelectedFallback() {
        assertEquals(
            SttModel.ZIPFORMER,
            SttModelSelector.pickForLanguage(
                null,
                setOf(SttModel.HINDI, SttModel.ZIPFORMER),
                SttModel.ZIPFORMER,
            ),
        )
    }

    @Test
    fun gujaratiDoesNotPickHindiOrMultiWhenPreferredMissing() {
        assertEquals(
            SttModel.ZIPFORMER,
            SttModelSelector.pickForLanguage(
                "gu",
                setOf(SttModel.HINDI, SttModel.MULTI, SttModel.ZIPFORMER),
                SttModel.ZIPFORMER,
            ),
        )
    }

    @Test
    fun preferredModelsExposeCorrectModelOrder() {
        assertEquals(
            listOf(SttModel.PARAKEET, SttModel.ZIPFORMER, SttModel.MULTI),
            SttModelSelector.preferredModelsForLanguage("en"),
        )
        assertEquals(
            listOf(SttModel.HINDI),
            SttModelSelector.preferredModelsForLanguage("ur-PK"),
        )
        assertEquals(
            listOf(SttModel.GUJARATI),
            SttModelSelector.preferredModelsForLanguage("gu"),
        )
        assertEquals(emptyList<SttModel>(), SttModelSelector.preferredModelsForLanguage("ko"))
    }
}
