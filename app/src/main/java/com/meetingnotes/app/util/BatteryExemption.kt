package com.meetingnotes.app.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Opens the right battery-exemption flow per device without requesting the
 * restricted REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission.
 *
 * Google Play restricts direct exemption requests, and Samsung One UI can
 * silently swallow that dialog. Instead: when already exempt open App Info
 * (useful for checking the current state); on Samsung go straight to App Info
 * where Battery -> Unrestricted is two taps; elsewhere open the system's
 * battery-optimization list first, then App Info as a fallback.
 */
object BatteryExemption {

    fun isExempt(context: Context): Boolean =
        runCatching {
            val pm = context.getSystemService(PowerManager::class.java)
            pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        }.getOrDefault(false)

    fun open(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        if (isExempt(context)) {
            tryStart(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            return
        }
        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            if (tryStart(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))) return
        }
        if (tryStart(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) return
        tryStart(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
    }

    private fun tryStart(context: Context, intent: Intent): Boolean = runCatching {
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
