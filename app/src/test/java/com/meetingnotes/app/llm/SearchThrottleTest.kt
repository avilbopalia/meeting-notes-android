package com.meetingnotes.app.llm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchThrottleTest {
    @Test
    fun fallbackAllowsFirstSearchThenWaitsFullInterval() {
        var now = 1_000_000L
        val throttle = SearchThrottle { now }

        assertTrue(throttle.canRunFallback())
        throttle.markFallback()
        assertFalse(throttle.canRunFallback())

        now += SearchThrottle.FALLBACK_INTERVAL_MS - 1
        assertFalse(throttle.canRunFallback())

        now += 1
        assertTrue(throttle.canRunFallback())
    }

    @Test
    fun markingAgainRestartsTheInterval() {
        var now = 50_000L
        val throttle = SearchThrottle { now }
        throttle.markFallback()
        now += 30_000
        assertFalse(throttle.canRunFallback())
        throttle.markFallback()
        now += 44_999
        assertFalse(throttle.canRunFallback())
        now += 1
        assertTrue(throttle.canRunFallback())
    }
}
