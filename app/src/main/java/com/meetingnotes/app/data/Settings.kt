package com.meetingnotes.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import com.meetingnotes.app.stt.SttModel
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

enum class LlmProvider { OPENCODE_GO, LOCAL }
enum class EnginePref { AUTO, SHERPA, ANDROID }
enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    FLEXOKI_LIGHT("Flexoki Light"),
    DARK("Dark");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT, FLEXOKI_LIGHT -> false
        DARK -> true
    }
}

enum class FontScale(val factor: Float, val label: String) {
    SMALL(0.9f, "Small"),
    MEDIUM(1.0f, "Medium"),
    LARGE(1.15f, "Large"),
    EXTRA_LARGE(1.3f, "Extra large"),
}

/** Minutes structure preset (Settings default; General = free-form sections). */
enum class MinutesTemplate(val label: String, val instruction: String) {
    AUTO("Auto (detect)", ""),
    GENERAL("General", ""),
    STANDUP("Standup", "Structure the minutes for a standup: updates per person only when stated, blockers, and today's commitments."),
    ONE_ON_ONE("1:1", "Structure the minutes for a 1:1: topics discussed, feedback exchanged, and agreed follow-ups."),
    DECISION_LOG("Decision log", "Structure the minutes as a decision log: each decision with the context and rationale as stated in the transcript."),
    INTERVIEW("Interview", "Structure the minutes as an interview record: questions asked and answers summarized faithfully; strengths/risks only as evidenced in the transcript."),
    SALES("Sales call", "Structure the minutes for a sales call: customer needs, pain points, budget/timeline only when stated, objections, and agreed next steps."),
}

enum class AppFontFamily(val label: String) {
    SANS("Sans"),
    SERIF("Serif"),
    MONO("Monospace"),
}

data class SettingsSnapshot(
    val provider: LlmProvider = LlmProvider.OPENCODE_GO,
    val baseUrl: String = "https://opencode.ai/zen/go/v1",
    val model: String = "deepseek-v4.1-flash",
    val enginePref: EnginePref = EnginePref.AUTO,
    /** Which offline model to use when Sherpa is active (downloaded separately). */
    val sttModel: SttModel = SttModel.ZIPFORMER,
    /** Detect the spoken language at recording start and pick a matching offline model. */
    val autoSelectModel: Boolean = false,
    /** Live AI participant contributions during recording. */
    val participantEnabled: Boolean = true,
    /** Speak AI answers aloud via TTS (off by default; mic may hear it). */
    val ttsEnabled: Boolean = false,
    /** Floating overlay feed over other apps (needs overlay permission). */
    val overlayEnabled: Boolean = true,
    /** DuckDuckGo web grounding for Galadriel answers (free, no key). */
    val webSearchEnabled: Boolean = true,
    /** Mix device output audio (calls/media via playback capture, consent per
     *  recording) into the mic stream so online participants are transcribed. */
    val playbackCaptureEnabled: Boolean = false,
    /** Draft talking points entered before recording (consumed at meeting start). */
    val preMeetingPoints: List<String> = emptyList(),
    /** Default minutes template preset for final summaries. */
    val minutesTemplate: MinutesTemplate = MinutesTemplate.AUTO,
    /** Optional user-configured prompt instruction appended to final minutes system prompt. */
    val customPromptInstruction: String = "",
    /** Optional BCP-47 language tag for Android STT / TTS (blank = device default Locale). */
    val sttLanguageTag: String = "",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val fontScale: FontScale = FontScale.MEDIUM,
    val fontFamily: AppFontFamily = AppFontFamily.SANS,
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val PROVIDER = stringPreferencesKey("provider")
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL = stringPreferencesKey("model")
        val ENGINE = stringPreferencesKey("engine_pref")
        val STT_MODEL = stringPreferencesKey("stt_model")
        val AUTO_SELECT_MODEL = booleanPreferencesKey("auto_select_model")
        val PARTICIPANT = booleanPreferencesKey("participant_enabled")
        val TTS = booleanPreferencesKey("tts_enabled")
        val OVERLAY = booleanPreferencesKey("overlay_enabled")
        val WEB_SEARCH = booleanPreferencesKey("web_search_enabled")
        val PLAYBACK_CAPTURE = booleanPreferencesKey("playback_capture_enabled")
        val MINUTES_TEMPLATE = stringPreferencesKey("minutes_template")
        val CUSTOM_PROMPT_INSTRUCTION = stringPreferencesKey("custom_prompt_instruction")
        val STT_LANGUAGE_TAG = stringPreferencesKey("stt_language_tag")
        val PRE_POINTS = stringPreferencesKey("pre_meeting_points")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FONT_SCALE = stringPreferencesKey("font_scale")
        val FONT_FAMILY = stringPreferencesKey("font_family")
    }

    val flow: Flow<SettingsSnapshot> = context.dataStore.data.map { p ->
        SettingsSnapshot(
            provider = runCatching { LlmProvider.valueOf(p[Keys.PROVIDER] ?: "") }
                .getOrDefault(LlmProvider.OPENCODE_GO),
            baseUrl = p[Keys.BASE_URL]?.takeIf { it.isNotBlank() } ?: SettingsSnapshot().baseUrl,
            model = p[Keys.MODEL]?.takeIf { it.isNotBlank() } ?: SettingsSnapshot().model,
            enginePref = runCatching { EnginePref.valueOf(p[Keys.ENGINE] ?: "") }
                .getOrDefault(EnginePref.AUTO),
            sttModel = runCatching { SttModel.valueOf(p[Keys.STT_MODEL] ?: "") }
                .getOrDefault(SttModel.ZIPFORMER),
            autoSelectModel = p[Keys.AUTO_SELECT_MODEL] ?: false,
            participantEnabled = p[Keys.PARTICIPANT] ?: true,
            ttsEnabled = p[Keys.TTS] ?: false,
            overlayEnabled = p[Keys.OVERLAY] ?: true,
            webSearchEnabled = p[Keys.WEB_SEARCH] ?: true,
            playbackCaptureEnabled = p[Keys.PLAYBACK_CAPTURE] ?: false,
            preMeetingPoints = (p[Keys.PRE_POINTS] ?: "")
                .split("\n").map { it.trim() }.filter { it.isNotEmpty() }.take(20),
            minutesTemplate = runCatching { MinutesTemplate.valueOf(p[Keys.MINUTES_TEMPLATE] ?: "") }
                .getOrDefault(MinutesTemplate.AUTO),
            customPromptInstruction = p[Keys.CUSTOM_PROMPT_INSTRUCTION] ?: "",
            sttLanguageTag = p[Keys.STT_LANGUAGE_TAG] ?: "",
            themeMode = runCatching { ThemeMode.valueOf(p[Keys.THEME_MODE] ?: "") }
                .getOrDefault(ThemeMode.SYSTEM),
            fontScale = runCatching { FontScale.valueOf(p[Keys.FONT_SCALE] ?: "") }
                .getOrDefault(FontScale.MEDIUM),
            fontFamily = runCatching { AppFontFamily.valueOf(p[Keys.FONT_FAMILY] ?: "") }
                .getOrDefault(AppFontFamily.SANS),
        )
    }

    suspend fun snapshot(): SettingsSnapshot = flow.first()

    suspend fun setProvider(provider: LlmProvider) =
        context.dataStore.edit { it[Keys.PROVIDER] = provider.name }

    suspend fun setBaseUrl(url: String) =
        context.dataStore.edit { it[Keys.BASE_URL] = url.trim() }

    suspend fun setModel(model: String) =
        context.dataStore.edit { it[Keys.MODEL] = model.trim() }

    suspend fun setEnginePref(pref: EnginePref) =
        context.dataStore.edit { it[Keys.ENGINE] = pref.name }

    suspend fun setSttModel(model: SttModel) =
        context.dataStore.edit { it[Keys.STT_MODEL] = model.name }

    suspend fun setAutoSelectModel(enabled: Boolean) =
        context.dataStore.edit { it[Keys.AUTO_SELECT_MODEL] = enabled }

    suspend fun setParticipantEnabled(enabled: Boolean) =
        context.dataStore.edit { it[Keys.PARTICIPANT] = enabled }

    suspend fun setTtsEnabled(enabled: Boolean) =
        context.dataStore.edit { it[Keys.TTS] = enabled }

    suspend fun setOverlayEnabled(enabled: Boolean) =
        context.dataStore.edit { it[Keys.OVERLAY] = enabled }

    suspend fun setWebSearchEnabled(enabled: Boolean) =
        context.dataStore.edit { it[Keys.WEB_SEARCH] = enabled }

    suspend fun setPlaybackCaptureEnabled(enabled: Boolean) =
        context.dataStore.edit { it[Keys.PLAYBACK_CAPTURE] = enabled }

    suspend fun setPreMeetingPoints(points: List<String>) =
        context.dataStore.edit {
            it[Keys.PRE_POINTS] = points.map { p -> p.trim().replace("\n", " ") }
                .filter { p -> p.isNotEmpty() }.take(20).joinToString("\n")
        }

    suspend fun setMinutesTemplate(template: MinutesTemplate) =
        context.dataStore.edit { it[Keys.MINUTES_TEMPLATE] = template.name }

    suspend fun setCustomPromptInstruction(value: String) =
        context.dataStore.edit { it[Keys.CUSTOM_PROMPT_INSTRUCTION] = value.trim() }

    suspend fun setSttLanguageTag(tag: String) =
        context.dataStore.edit { it[Keys.STT_LANGUAGE_TAG] = tag.trim() }

    suspend fun setThemeMode(mode: ThemeMode) =
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }

    suspend fun setFontScale(scale: FontScale) =
        context.dataStore.edit { it[Keys.FONT_SCALE] = scale.name }

    suspend fun setFontFamily(family: AppFontFamily) =
        context.dataStore.edit { it[Keys.FONT_FAMILY] = family.name }
}

/** Small storage abstractions so [ApiKeyStore] fallback/migration logic is unit-testable. */
internal interface KeyValueHandle {
    fun getString(key: String): String
    /** Returns true only when the write was durably committed. */
    fun putString(key: String, value: String): Boolean
    /** Returns true only when the clear was durably committed. */
    fun clear(): Boolean
    fun isEmpty(): Boolean
}

internal interface KeyStorage {
    /** Returns the encrypted store handle, or null when the Android Keystore is unavailable. */
    fun encrypted(): KeyValueHandle?
    fun plain(): KeyValueHandle
    fun deleteEncrypted()
    fun deletePlain()
}

private class SharedPrefsHandle(private val prefs: SharedPreferences) : KeyValueHandle {
    override fun getString(key: String): String = prefs.getString(key, "") ?: ""
    override fun putString(key: String, value: String): Boolean =
        prefs.edit().putString(key, value).commit()
    override fun clear(): Boolean = prefs.edit().clear().commit()
    override fun isEmpty(): Boolean = prefs.all.isEmpty()
}

private class AndroidKeyStorage(private val context: Context) : KeyStorage {
    override fun encrypted(): KeyValueHandle? {
        val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        val prefs = EncryptedSharedPreferences.create(
            ApiKeyStore.ENCRYPTED_PREFS,
            masterKeyAlias,
            context,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        return SharedPrefsHandle(prefs)
    }

    override fun plain(): KeyValueHandle =
        SharedPrefsHandle(context.getSharedPreferences(ApiKeyStore.PLAIN_PREFS, Context.MODE_PRIVATE))

    override fun deleteEncrypted() {
        runCatching { context.deleteSharedPreferences(ApiKeyStore.ENCRYPTED_PREFS) }
    }

    override fun deletePlain() {
        runCatching { context.deleteSharedPreferences(ApiKeyStore.PLAIN_PREFS) }
    }
}

/**
 * API key at rest: EncryptedSharedPreferences (AndroidKeyStore), with a private
 * plain-preferences fallback when the keystore is unavailable or fails.
 *
 * Data-loss rules:
 * - A transient encrypted-store init failure never deletes the encrypted store.
 * - Legacy plaintext is migrated with commit(); plaintext is cleared/deleted only
 *   after the encrypted write succeeds.
 * - If an encrypted write fails, the new value is committed to plain prefs with a
 *   fallback marker; when the encrypted store recovers, the marked (newer) value
 *   overwrites the stale encrypted value instead of being discarded.
 */
class ApiKeyStore private constructor(private val storage: KeyStorage) {
    constructor(context: Context) : this(AndroidKeyStorage(context))

    @Volatile
    private var encrypted: Boolean = false

    @Volatile
    private var cachedPrefs: KeyValueHandle? = null
    private val lock = Any()

    private fun prefs(): KeyValueHandle =
        cachedPrefs ?: synchronized(lock) { cachedPrefs ?: openPrefsLocked().also { cachedPrefs = it } }

    private fun fallbackToPlainPrefs(): KeyValueHandle = synchronized(lock) {
        encrypted = false
        storage.plain().also { cachedPrefs = it }
    }

    private fun openPrefsLocked(): KeyValueHandle {
        val enc = runCatching { storage.encrypted() }
            .onFailure { android.util.Log.w(LOG_TAG, "EncryptedSharedPreferences init failed", it) }
            .getOrNull()
        if (enc != null) {
            encrypted = true
            migrateLegacyPlainPrefs(enc)
            return enc
        }
        encrypted = false
        android.util.Log.w(LOG_TAG, "Encrypted prefs unavailable; using private fallback")
        return storage.plain()
    }

    private fun migrateLegacyPlainPrefs(enc: KeyValueHandle) {
        runCatching {
            val plain = storage.plain()
            val plainKey = plain.getString(KEY).trim()
            val plainHasFallbackMarker = plain.getString(PLAIN_MARKER) == "1"
            val encryptedKey = enc.getString(KEY).trim()
            if (plainKey.isNotEmpty() || plainHasFallbackMarker) {
                // Marked fallback value is newer than whatever the encrypted store holds;
                // legacy plaintext only fills an empty encrypted key.
                if (plainHasFallbackMarker || encryptedKey.isBlank()) {
                    if (!enc.putString(KEY, plainKey)) {
                        // Keep plaintext intact: clearing it now would lose the only copy.
                        android.util.Log.w(LOG_TAG, "Could not migrate key into encrypted prefs; keeping fallback")
                        return@runCatching
                    }
                }
            }
            if (!plain.isEmpty()) {
                if (plain.clear()) {
                    storage.deletePlain()
                }
            }
        }.onFailure { t ->
            android.util.Log.w(LOG_TAG, "Legacy plain prefs cleanup failed", t)
        }
    }

    fun isEncrypted(): Boolean {
        runCatching { prefs() }
        return encrypted
    }

    fun get(): String = try {
        val current = prefs()
        try {
            current.getString(KEY)
        } catch (t: Throwable) {
            if (!encrypted) throw t
            android.util.Log.w(LOG_TAG, "Encrypted prefs unreadable; falling back to private prefs", t)
            fallbackToPlainPrefs().getString(KEY)
        }
    } catch (t: Throwable) {
        android.util.Log.w(LOG_TAG, "API key read failed", t)
        ""
    }

    fun set(value: String) {
        val trimmed = value.trim()
        val current = try {
            prefs()
        } catch (t: Throwable) {
            android.util.Log.w(LOG_TAG, "Prefs unavailable; using private fallback", t)
            fallbackToPlainPrefs()
        }
        val wrote = runCatching { current.putString(KEY, trimmed) }.getOrDefault(false)
        if (wrote) return
        if (!encrypted) {
            android.util.Log.w(LOG_TAG, "API key write failed")
            return
        }
        android.util.Log.w(LOG_TAG, "Encrypted prefs unwritable; falling back to private prefs")
        val plain = fallbackToPlainPrefs()
        val keyWritten = runCatching { plain.putString(KEY, trimmed) }.getOrDefault(false)
        val markerWritten = keyWritten && runCatching { plain.putString(PLAIN_MARKER, "1") }.getOrDefault(false)
        if (!keyWritten || !markerWritten) {
            android.util.Log.w(LOG_TAG, "API key write failed")
        }
    }

    fun hasKey(): Boolean = get().isNotBlank()

    internal companion object {
        const val KEY = "openai_compat_api_key"
        const val PLAIN_MARKER = "fallback_marker"
        const val ENCRYPTED_PREFS = "secure_keys"
        const val PLAIN_PREFS = "secure_keys_plain"
        private const val LOG_TAG = "ApiKeyStore"

        /** Test factory bypassing Android Keystore/SharedPreferences. */
        internal fun forStorage(storage: KeyStorage): ApiKeyStore = ApiKeyStore(storage)
    }
}
