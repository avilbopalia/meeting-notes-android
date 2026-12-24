package com.meetingnotes.app.stt

/** Chooses the best downloaded offline model for a detected spoken language. */
object SttModelSelector {
    /** Languages handled by the streaming 8-language Zipformer. */
    private val MULTI_MODEL_LANGUAGES = setOf("ar", "id", "ja", "ru", "th", "vi", "zh")

    private fun normalize(languageCode: String?): String? =
        languageCode?.trim()?.lowercase()?.substringBefore('-')?.takeIf { it.isNotEmpty() }

    /**
     * Models that can transcribe the detected language, best first. Whisper
     * tiny often labels Hindi speech as Urdu (`ur`), so both route to Hindi.
     */
    fun preferredModelsForLanguage(languageCode: String?): List<SttModel> {
        val lang = normalize(languageCode) ?: return emptyList()
        return when (lang) {
            "en" -> listOf(SttModel.PARAKEET, SttModel.ZIPFORMER, SttModel.MULTI)
            "hi", "ur" -> listOf(SttModel.HINDI)
            "gu" -> listOf(SttModel.GUJARATI)
            in MULTI_MODEL_LANGUAGES -> listOf(SttModel.MULTI)
            else -> emptyList()
        }
    }

    /**
     * Preference order per detected language. Falls back to [fallback] when it
     * is downloaded, otherwise to any downloaded model; returns null only when
     * no offline model is available.
     */
    fun pickForLanguage(
        languageCode: String?,
        downloaded: Set<SttModel>,
        fallback: SttModel,
    ): SttModel? {
        if (downloaded.isEmpty()) return null
        val lang = normalize(languageCode)
        if (lang == null) {
            return fallback.takeIf { it in downloaded } ?: downloaded.first()
        }
        return preferredModelsForLanguage(lang).firstOrNull { it in downloaded }
            ?: fallback.takeIf { it in downloaded }
            ?: downloaded.first()
    }

    fun languageDisplayName(languageCode: String?): String? = when (normalize(languageCode)) {
        "en" -> "English"
        "hi", "ur" -> "Hindi"
        "gu" -> "Gujarati"
        "ar" -> "Arabic"
        "id" -> "Indonesian"
        "ja" -> "Japanese"
        "ru" -> "Russian"
        "th" -> "Thai"
        "vi" -> "Vietnamese"
        "zh" -> "Chinese"
        else -> normalize(languageCode)?.uppercase()
    }
}
