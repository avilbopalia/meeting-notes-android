package com.meetingnotes.app.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Speaks AI-participant answers aloud (opt-in setting, default off; summoned
 * answers always speak). Lazily initializes the platform TTS engine with a
 * serialized pending queue; a failed init clears state so the next speak()
 * retries instead of staying disabled until the next recording.
 * Note: the microphone can hear this — that's why it is off by default.
 */
class TtsSpeaker(
    context: Context,
    private val languageTag: String = "",
) {
    private val appContext = context.applicationContext
    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var initializing = false
    private val pending = ArrayDeque<String>()

    fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val engine = tts
        if (engine != null && ready) {
            speakNow(engine, clean)
        } else {
            synchronized(pending) { pending.addLast(clean) }
            ensureInit()
        }
    }

    private fun ensureInit() {
        synchronized(pending) {
            if (tts != null || initializing) return
            initializing = true
        }
        val created = TextToSpeech(appContext) { status ->
            val engine = tts
            synchronized(pending) { initializing = false }
            if (status == TextToSpeech.SUCCESS && engine != null) {
                ready = true
                configureLocale(engine)
                while (true) {
                    val next = synchronized(pending) {
                        if (pending.isEmpty()) null else pending.removeFirst()
                    } ?: break
                    speakNow(engine, next)
                }
            } else {
                // Allow a later speak() to retry initialization.
                ready = false
                synchronized(pending) { tts = null }
                runCatching { engine?.shutdown() }
            }
        }
        synchronized(pending) {
            if (tts == null) tts = created
            else runCatching { created.shutdown() }
        }
    }

    private fun configureLocale(engine: TextToSpeech) {
        val requested = languageTag.trim().takeIf { it.isNotEmpty() }
            ?.let { runCatching { Locale.forLanguageTag(it) }.getOrNull() }
            ?.takeIf { it.language.isNotBlank() }
        val candidates = listOfNotNull(requested, Locale.getDefault(), Locale.US).distinct()
        for (locale in candidates) {
            val res = runCatching { engine.setLanguage(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED) {
                return
            }
        }
    }

    private fun speakNow(engine: TextToSpeech, text: String) {
        runCatching {
            engine.speak(text.take(600), TextToSpeech.QUEUE_ADD, null, "participant-${System.currentTimeMillis()}")
        }
    }

    fun shutdown() {
        val engine = tts
        tts = null
        ready = false
        initializing = false
        synchronized(pending) { pending.clear() }
        runCatching { engine?.stop(); engine?.shutdown() }
    }
}
