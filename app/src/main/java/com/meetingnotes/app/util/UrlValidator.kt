package com.meetingnotes.app.util

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Validates and normalizes OpenAI-compatible API base URLs.
 * - Requires HTTP(S) URLs parsed by OkHttp's HttpUrl
 * - Strips trailing slashes and accidental `/chat/completions` suffix
 * - Requires `https://` for all hosts except explicit loopback/emulator addresses
 */
object UrlValidator {
    // Cleartext allowlist matches res/xml/network_security_config.xml exactly.
    // IPv6 loopback is intentionally not allowed: Android's network-security-config
    // domain matching for IPv6 literals is inconsistent across API levels.
    private val LOCAL_CLEARTEXT_HOSTS = setOf(
        "localhost",
        "127.0.0.1",
        "10.0.2.2",
    )

    fun normalizeBaseUrl(raw: String): Result<String> {
        var trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Base URL cannot be empty"))
        }
        if (trimmed.endsWith("/chat/completions", ignoreCase = true)) {
            trimmed = trimmed.dropLast("/chat/completions".length).trimEnd('/')
        }
        val parsed = trimmed.toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("Enter a valid HTTP(S) base URL"))
        val scheme = parsed.scheme.lowercase()
        if (scheme != "https" && scheme != "http") {
            return Result.failure(IllegalArgumentException("Base URL must use https:// or local http://"))
        }
        val host = parsed.host.lowercase()
        if (host.isBlank()) {
            return Result.failure(IllegalArgumentException("Base URL must include a host"))
        }
        if (scheme == "http" && host !in LOCAL_CLEARTEXT_HOSTS) {
            return Result.failure(
                IllegalArgumentException("HTTPS is required for remote endpoints ($host)")
            )
        }
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return Result.failure(IllegalArgumentException("Endpoint URL must not contain embedded credentials."))
        }
        if (parsed.query != null || parsed.fragment != null) {
            return Result.failure(IllegalArgumentException("Base URL must not include query or fragment"))
        }
        return Result.success(parsed.toString().trimEnd('/'))
    }

    fun isSafeBaseUrl(raw: String): Boolean = normalizeBaseUrl(raw).isSuccess
}
