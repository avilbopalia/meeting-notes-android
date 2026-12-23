package com.meetingnotes.app.audio

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock

/**
 * One-time MediaProjection consent handed from Home (activity-result callback)
 * to RecordingService. Android requires the user to approve playback capture
 * per session; the granted intent is consumed exactly once by the service.
 * All access is synchronized because Home's result callback and the service
 * run on different threads.
 */
object PlaybackCaptureHolder {
    /** Consent tokens are one-shot and only meant for the start they were granted for. */
    const val CONSENT_TTL_MS = 5 * 60_000L

    private val lock = Any()

    private var resultCode: Int = 0
    private var data: Intent? = null
    private var grantedAtRealtimeMs: Long = 0L

    fun grant(code: Int, intent: Intent) {
        synchronized(lock) {
            resultCode = code
            data = intent
            grantedAtRealtimeMs = SystemClock.elapsedRealtime()
        }
    }

    fun hasConsent(): Boolean = synchronized(lock) { hasValidConsentLocked() }

    private fun hasValidConsentLocked(): Boolean {
        if (data == null || resultCode == 0) return false
        val age = SystemClock.elapsedRealtime() - grantedAtRealtimeMs
        return age in 0..CONSENT_TTL_MS
    }

    fun clear() {
        synchronized(lock) {
            data = null
            resultCode = 0
            grantedAtRealtimeMs = 0L
        }
    }

    /** Output devices that mean "headphones on" (wired/BT/USB headsets). */
    private val headphoneOutputTypes = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID,
    )

    /**
     * True when headphones are connected. Playback capture is only needed then:
     * in speaker mode the mic already hears device output, so no consent
     * prompt and no capture run at all.
     */
    fun headsetOutputConnected(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(AudioManager::class.java) ?: return false
        manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .any { it.type in headphoneOutputTypes }
    }.getOrDefault(false)

    /**
     * Returns and clears the stored consent, or null when none is pending or
     * the token is stale. Validity is re-checked under the lock so a token
     * cannot expire between [hasConsent] and [consume].
     */
    fun consume(): Pair<Int, Intent>? = synchronized(lock) {
        val intent = data
        val code = resultCode
        val valid = hasValidConsentLocked()
        data = null
        resultCode = 0
        grantedAtRealtimeMs = 0L
        if (!valid || intent == null || code == 0) null else code to intent
    }
}
