package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import java.net.URI

/**
 * Settings for any OpenAI-compatible Responses API endpoint that supports image input.
 * The base URL is stored as entered by the user and normalized before API requests are built.
 */
data class OpenAiCompatibleConfig(
    val baseUrl: String = "",
    val apiKey: String = "",
    val modelId: String = "",
    val thinkingEnabled: Boolean = false,
    val thinkingEffort: VlmThinkingEffort = VlmThinkingEffort.MEDIUM,
) {
    val normalizedBaseUrl: String
        get() = normalizeBaseUrl(baseUrl)

    val isValidBaseUrl: Boolean
        get() = validateBaseUrl(baseUrl)

    val isConfigured: Boolean
        get() = isValidBaseUrl && modelId.isNotBlank()

    val modelsEndpoint: String
        get() = "$normalizedBaseUrl/models"

    val responsesEndpoint: String
        get() = "$normalizedBaseUrl/responses"

    companion object {
        private const val DEFAULT_API_PATH = "/v1"

        private val endpointSuffixes = listOf("/responses", "/chat/completions", "/models")

        fun normalizeBaseUrl(raw: String): String {
            var url = raw.trim()
            if (url.isEmpty()) return ""
            while (url.endsWith("/")) {
                url = url.dropLast(1)
            }

            endpointSuffixes.forEach { suffix ->
                if (url.endsWith(suffix, ignoreCase = true)) {
                    url = url.dropLast(suffix.length).trimEnd('/')
                }
            }

            val schemeSeparator = url.indexOf("://")
            if (schemeSeparator < 0) return url

            val pathStart = url.indexOf('/', schemeSeparator + 3)
            if (pathStart < 0) {
                return "$url$DEFAULT_API_PATH"
            }

            val path = url.substring(pathStart).trim('/')
            return if (path.isEmpty()) {
                "${url.substring(0, pathStart)}$DEFAULT_API_PATH"
            } else {
                url
            }
        }

        fun validateBaseUrl(raw: String): Boolean {
            val normalized = normalizeBaseUrl(raw)
            if (normalized.isEmpty()) return false
            return runCatching {
                val uri = URI(normalized)
                val scheme = uri.scheme?.lowercase()
                (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
            }.getOrDefault(false)
        }
    }
}
