package com.nutrilens.app.ai

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Both endpoints and their limits: https://docs.nano-gpt.com/api-reference/miscellaneous/api-hosts
internal const val NANO_DIRECT = "https://api.nano-gpt.com/api/v1"
internal const val NANO_WEBSITE = "https://nano-gpt.com/api/v1"

internal class NanoEndpointException : IllegalArgumentException(
    "Проверьте адрес NanoGPT. Укажите HTTPS-адрес без ключа или очистите поле для автоматического подключения."
)

internal data class NanoEndpoints(val primary: HttpUrl, val alternate: HttpUrl?)

/** Explicit custom servers stay pinned. Never send a custom token to the default service. */
internal fun nanoEndpoints(endpoint: String, path: String): NanoEndpoints {
    if (endpoint.isBlank()) {
        return NanoEndpoints("$NANO_DIRECT/$path".toHttpUrl(), "$NANO_WEBSITE/$path".toHttpUrl())
    }
    val raw = endpoint.trim()
    val url = raw.toHttpUrlOrNull()
    if (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.query != null || url.fragment != null || !raw.startsWith("https://", ignoreCase = true)) {
        throw NanoEndpointException()
    }
    val prefix = url.encodedPath.trimEnd('/').removeSuffix("/chat/completions")
    val api = when {
        prefix.endsWith("/v1") -> prefix
        prefix.endsWith("/api") -> "$prefix/v1"
        else -> "$prefix/api/v1"
    }
    return NanoEndpoints(url.newBuilder().encodedPath("$api/$path").build(), null)
}
