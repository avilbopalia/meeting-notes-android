package com.meetingnotes.app.stt

/** Chooses the best downloaded offline model for a detected spoken language. */
object SttModelSelector {
    /** Indian languages covered by Dolphin's regional model. */
    private val INDIC_MODEL_LANGUAGES = setOf(
        "hi", "gu", "bn", "mr", "ta", "te", "pa", "or", "ne", "ur", "ks",
    )

    /** Languages handled by the streaming 8-language Zipformer. */
    private val MULTI_MODEL_LANGUAGES = setOf("ar", "id", "ja", "ru", "th", "vi", "zh")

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
        val lang = languageCode?.trim()?.lowercase()?.substringBefore('-')?.takeIf { it.isNotEmpty() }
        if (lang == null) {
            return fallback.takeIf { it in downloaded } ?: downloaded.first()
        }
        val preferred = when (lang) {
            "en" -> listOf(SttModel.ZIPFORMER, SttModel.PARAKEET, SttModel.MULTI)
            "hi", "gu", "ko" -> listOf(SttModel.INDIC)
            in INDIC_MODEL_LANGUAGES -> listOf(SttModel.INDIC)
            in MULTI_MODEL_LANGUAGES -> listOf(SttModel.MULTI, SttModel.INDIC)
            else -> listOf(SttModel.INDIC, SttModel.MULTI, SttModel.ZIPFORMER, SttModel.PARAKEET)
        }
        return preferred.firstOrNull { it in downloaded }
            ?: fallback.takeIf { it in downloaded }
            ?: downloaded.first()
    }
}
