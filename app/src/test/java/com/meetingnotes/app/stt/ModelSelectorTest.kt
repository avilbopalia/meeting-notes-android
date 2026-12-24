package com.meetingnotes.app.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelSelectorTest {
    private val allDownloaded = SttModel.entries.toSet()

    @Test
    fun englishPrefersFastEnglishZipformer() {
        assertEquals(
            SttModel.ZIPFORMER,
            SttModelSelector.pickForLanguage("en-US", allDownloaded, SttModel.MULTI),
        )
    }

    @Test
    fun hindiAndGujaratiPickIndianDolphinModel() {
        assertEquals(
            SttModel.INDIC,
            SttModelSelector.pickForLanguage("hi", allDownloaded, SttModel.ZIPFORMER),
        )
        assertEquals(
            SttModel.INDIC,
            SttModelSelector.pickForLanguage("gu-IN", allDownloaded, SttModel.ZIPFORMER),
        )
    }

    @Test
    fun otherIndianLanguagesAlsoUseDolphin() {
        assertEquals(
            SttModel.INDIC,
            SttModelSelector.pickForLanguage("mr", allDownloaded, SttModel.ZIPFORMER),
        )
        assertEquals(
            SttModel.INDIC,
            SttModelSelector.pickForLanguage("ta", allDownloaded, SttModel.ZIPFORMER),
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
    fun koreanFallsBackToDolphinSinceKoreanZipformerWasRemoved() {
        assertEquals(
            SttModel.INDIC,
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
                setOf(SttModel.INDIC, SttModel.ZIPFORMER),
                SttModel.ZIPFORMER,
            ),
        )
    }

    @Test
    fun indicLanguageDoesNotPickUnsupportedMultiModel() {
        assertEquals(
            SttModel.ZIPFORMER,
            SttModelSelector.pickForLanguage(
                "gu",
                setOf(SttModel.MULTI, SttModel.ZIPFORMER),
                SttModel.ZIPFORMER,
            ),
        )
    }
}
