package com.meetingnotes.app.ui

import com.meetingnotes.app.data.EnginePref
import com.meetingnotes.app.stt.SttModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSettingsGuidanceTest {
    @Test
    fun parakeetIsRecommendedForEnglishAccuracy() {
        val parakeet = sttModelGuide(SttModel.PARAKEET)
        val zipformer = sttModelGuide(SttModel.ZIPFORMER)
        assertTrue(parakeet.recommended)
        assertFalse(zipformer.recommended)
        assertEquals("English", parakeet.language)
        assertEquals("~661 MB", parakeet.size)
        assertTrue(zipformer.speedAccuracy.contains("Lower accuracy"))
    }

    @Test
    fun heavierModelExplainsAccuracyTradeOff() {
        val guide = sttModelGuide(SttModel.PARAKEET)
        assertTrue(guide.recommended)
        assertTrue(guide.speedAccuracy.contains("Highest accuracy"))
        assertTrue(guide.speedAccuracy.contains("Slower"))
    }

    @Test
    fun indianModelsDescribeHindiAndGujaratiSeparately() {
        val hindi = sttModelGuide(SttModel.HINDI)
        val gujarati = sttModelGuide(SttModel.GUJARATI)
        assertEquals("Hindi", hindi.language)
        assertEquals("Gujarati", gujarati.language)
        assertTrue(hindi.bestFor.contains("Hindi"))
        assertTrue(gujarati.bestFor.contains("Gujarati"))
        assertEquals("~198 MB", hindi.size)
        assertEquals("~198 MB", gujarati.size)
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

    @Test
    fun autoPickWithoutLanguageDetectorNeedsAction() {
        val summary = speechSetupSummary(
            enginePref = EnginePref.AUTO,
            selectedModel = SttModel.ZIPFORMER,
            selectedModelReady = true,
            autoSelectModel = true,
            languageIdReady = false,
            anyOfflineModelReady = true,
        )
        assertTrue(summary.needsAction)
        assertTrue(summary.detail.contains("language detector"))
    }

    @Test
    fun autoPickWithoutOfflineModelNeedsAction() {
        val summary = speechSetupSummary(
            enginePref = EnginePref.AUTO,
            selectedModel = SttModel.HINDI,
            selectedModelReady = false,
            autoSelectModel = true,
            languageIdReady = true,
            anyOfflineModelReady = false,
        )
        assertTrue(summary.needsAction)
        assertTrue(summary.detail.contains("offline model"))
    }

    @Test
    fun autoPickReadyExplainsFallback() {
        val summary = speechSetupSummary(
            enginePref = EnginePref.AUTO,
            selectedModel = SttModel.ZIPFORMER,
            selectedModelReady = true,
            autoSelectModel = true,
            languageIdReady = true,
            anyOfflineModelReady = true,
        )
        assertFalse(summary.needsAction)
        assertEquals("Auto language detection", summary.title)
        assertTrue(summary.detail.contains("fallback"))
    }
}
