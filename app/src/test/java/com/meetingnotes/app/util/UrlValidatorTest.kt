package com.meetingnotes.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlValidatorTest {
    @Test
    fun acceptsAndNormalizesHttpsAndLocalHttpUrls() {
        val validCases = mapOf(
            "https://opencode.ai/zen/go/v1" to "https://opencode.ai/zen/go/v1",
            "  https://api.openai.com/v1/  " to "https://api.openai.com/v1",
            "https://api.openai.com/v1/chat/completions" to "https://api.openai.com/v1",
            "https://openrouter.ai/api/v1/CHAT/COMPLETIONS/" to "https://openrouter.ai/api/v1",
            "http://localhost:11434/v1" to "http://localhost:11434/v1",
            "http://127.0.0.1:8080/v1/" to "http://127.0.0.1:8080/v1",
            "http://10.0.2.2:1234/v1/chat/completions" to "http://10.0.2.2:1234/v1",
        )
        for ((input, expected) in validCases) {
            assertTrue("expected safe: $input", UrlValidator.isSafeBaseUrl(input))
            assertEquals(expected, UrlValidator.normalizeBaseUrl(input).getOrThrow())
        }
    }

    @Test
    fun rejectsRemoteHttpBlankAndUnsupportedSchemes() {
        val invalidInputs = listOf(
            "",
            "   ",
            "opencode.ai/zen/go/v1",
            "http://api.openai.com/v1",
            "http://example.com:8080/v1",
            "http://192.168.1.50:11434/v1",
            "http://[::1]:11434/v1",
            "ftp://127.0.0.1/v1",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "https://api.openai.com/v1?foo=bar",
            "https://api.openai.com/v1#section",
        )
        for (input in invalidInputs) {
            assertFalse("expected rejected: '$input'", UrlValidator.isSafeBaseUrl(input))
            assertTrue("expected failure for: '$input'", UrlValidator.normalizeBaseUrl(input).isFailure)
        }
    }

    @Test
    fun rejectsEmbeddedUserinfoCredentials() {
        val withCredentials = listOf(
            "https://user:pass@api.openai.com/v1",
            "https://token@api.openai.com/v1",
            "http://user:pass@localhost:11434/v1",
        )
        for (input in withCredentials) {
            assertFalse("expected userinfo rejected: $input", UrlValidator.isSafeBaseUrl(input))
            val err = UrlValidator.normalizeBaseUrl(input).exceptionOrNull()
            assertTrue("expected failure for: $input", err != null)
        }
    }
}
