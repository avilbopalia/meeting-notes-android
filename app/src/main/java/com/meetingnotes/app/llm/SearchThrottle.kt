package com.meetingnotes.app.llm

import android.os.SystemClock

/**
 * Shared throttle for the "last question" fallback web search in normal
 * Galadriel turns. A single process-wide instance means the 45-second debounce
 * holds across per-turn summarizer instances and sessions.
 */
class SearchThrottle(
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    @Volatile
    private var lastFallbackSearchAtMs: Long = clock() - FALLBACK_INTERVAL_MS

    fun canRunFallback(): Boolean =
        clock() - lastFallbackSearchAtMs >= FALLBACK_INTERVAL_MS

    fun markFallback() {
        lastFallbackSearchAtMs = clock()
    }

    companion object {
        const val FALLBACK_INTERVAL_MS = 45_000L
        val shared = SearchThrottle()
    }
}
