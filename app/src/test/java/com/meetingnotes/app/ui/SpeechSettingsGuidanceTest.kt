package com.meetingnotes.app.ui

import com.meetingnotes.app.data.EnginePref
import com.meetingnotes.app.stt.SttModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSettingsGuidanceTest {
    @Test
    fun defaultModelIsRecommendedAndPlainLanguage() {
        val guide = sttModelGuide(SttModel.ZIPFORMER)
        assertTrue(guide.recommended)
        assertEquals("English", guide.language)
        assertEquals("~66 MB", guide.size)
    }

    @Test
    fun heavierModelExplainsAccuracyTradeOff() {
        val guide = sttModelGuide(SttModel.PARAKEET)
        assertFalse(guide.recommended)
        assertTrue(guide.speedAccuracy.contains("Highest accuracy"))
        assertTrue(guide.speedAccuracy.contains("Slower"))
    }

    @Test
    fun languageModelsDescribeTheirLanguages() {
        assertEquals("Korean", sttModelGuide(SttModel.KOREAN).language)
        assertEquals("8 languages", sttModelGuide(SttModel.MULTI).language)
    }

    @Test
    fun offlineWithoutDownloadedModelNeedsAction() {
        val summary = speechSetupSummary(EnginePref.SHERPA, SttModel.ZIPFORMER, selectedModelReady = false)
        assertTrue(summary.needsAction)
        assertTrue(summary.detail.contains("download"))
    }

    @Test
    fun androidModeClearlyExplainsTextOnlyLimit() {
        val summary = speechSetupSummary(EnginePref.ANDROID, SttModel.ZIPFORMER, selectedModelReady = true)
        assertFalse(summary.needsAction)
        assertTrue(summary.detail.contains("no audio file"))
    }

    @Test
    fun autoFallsBackWhenNoModelIsDownloaded() {
        val summary = speechSetupSummary(EnginePref.AUTO, SttModel.ZIPFORMER, selectedModelReady = false)
        assertFalse(summary.needsAction)
        assertEquals("Auto · Phone built-in fallback", summary.title)
    }
}
