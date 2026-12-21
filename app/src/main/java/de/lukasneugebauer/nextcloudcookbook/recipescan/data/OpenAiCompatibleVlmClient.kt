package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeJsonGrammar
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeResponseSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OpenAiCompatibleApiException(
    message: String,
    val httpCode: Int? = null,
    val isProtocolError: Boolean = false,
    val isEmptyContent: Boolean = false,
    val finishReason: String? = null,
) : IOException(message) {
    constructor(
        message: String,
        cause: Throwable,
    ) : this(
        message = message,
        httpCode = null,
        isProtocolError = false,
    ) {
        initCause(cause)
    }
}

/**
 * Model metadata returned by `GET {baseUrl}/models`.
 * [supportsReasoningEffort] is `true` or `false` when the server advertises per-model
 * `supported_parameters` (e.g. OpenRouter), or `null` when the endpoint does not expose
 * parameter capabilities (e.g. standard OpenAI `/v1/models`).
 */
data class OpenAiModelInfo(
    val id: String,
    val supportsReasoningEffort: Boolean? = null,
)

/** How strictly a Responses API request constrains the model to structured JSON output. */
internal enum class ResponseFormat {
    JSON_SCHEMA,
    JSON_OBJECT,
    NONE,
    ;

    fun simpler(): ResponseFormat =
        when (this) {
            JSON_SCHEMA -> JSON_OBJECT
            JSON_OBJECT -> NONE
            NONE -> NONE
        }
}

/**
 * Minimal client for arbitrary OpenAI-compatible HTTP endpoints:
 * - `GET {baseUrl}/models` to discover selectable model IDs
 * - `POST {baseUrl}/responses` with a base64 `input_image` data URL for vision extraction
 */
@Singleton
class OpenAiCompatibleVlmClient
    @Inject
    constructor(
        okHttpClient: OkHttpClient,
    ) {
        private var retryDelay: suspend (Long) -> Unit = { delay(it) }

        internal constructor(
            okHttpClient: OkHttpClient,
            retryDelay: suspend (Long) -> Unit,
        ) : this(okHttpClient) {
            this.retryDelay = retryDelay
        }

        private val client: OkHttpClient =
            okHttpClient
                .newBuilder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .readTimeout(REMOTE_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()

        @Volatile
        private var activeCall: Call? = null

        suspend fun listModels(config: OpenAiCompatibleConfig): Result<List<String>> =
            listModelsWithCapabilities(config).map { models -> models.map { it.id } }

        suspend fun listModelsWithCapabilities(config: OpenAiCompatibleConfig): Result<List<OpenAiModelInfo>> =
            try {
                if (!config.isValidBaseUrl) {
                    throw OpenAiCompatibleApiException("Enter a valid http(s) endpoint URL.")
                }
                val request =
                    Request
                        .Builder()
                        .url(config.modelsEndpoint)
                        .get()
                        .applyAuthorization(config.apiKey)
                        .header("Accept", "application/json")
                        .build()
                val response = execute(request)
                response.use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val exception = buildHttpException(resp.code, body)
                        Timber.w("OpenAI-compatible GET %s failed: %s", config.modelsEndpoint, exception.message)
                        throw exception
                    }
                    Result.success(parseModelInfos(body))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }

        suspend fun extractRecipeJson(
            config: OpenAiCompatibleConfig,
            imageBase64: String,
            existingCategories: List<String> = emptyList(),
        ): String {
            if (!config.isConfigured) {
                throw OpenAiCompatibleApiException("Configure an OpenAI-compatible endpoint and model first.")
            }

            return executeResponseRequest(
                config = config,
                useStructuredOutput = true,
                initialIncludeReasoning = true,
            ) { includeTemperature, includeReasoning, responseFormat ->
                buildResponsesRequestJson(
                    config = config,
                    imageBase64 = imageBase64,
                    includeTemperature = includeTemperature,
                    includeReasoning = includeReasoning,
                    responseFormat = responseFormat,
                    existingCategories = existingCategories,
                )
            }
        }

        /**
         * Sends a minimal text-only Responses API request to verify that the configured API key
         * can call the selected model.
         */
        suspend fun testTextCompletion(
            config: OpenAiCompatibleConfig,
            maxTokens: Int = TEXT_TEST_MAX_TOKENS,
        ): Result<String> =
            try {
                if (!config.isConfigured) {
                    throw OpenAiCompatibleApiException("Configure an OpenAI-compatible endpoint and model first.")
                }
                val content =
                    executeResponseRequest(
                        config = config,
                        initialIncludeTemperature = false,
                        initialIncludeReasoning = false,
                        allowEmptyContent = true,
                    ) { includeTemperature, _, _ ->
                        buildTextResponsesRequestJson(
                            config = config,
                            maxOutputTokens = maxTokens,
                            includeTemperature = includeTemperature,
                        )
                    }
                Result.success(content)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }

        /**
         * Sends the synthetic recipe test image with the production extraction prompts
         * to verify image input support and schema-compliant response formatting.
         */
        suspend fun testVisionRecipeExtraction(
            config: OpenAiCompatibleConfig,
            imageBase64: String,
        ): Result<String> =
            try {
                if (!config.isConfigured) {
                    throw OpenAiCompatibleApiException("Configure an OpenAI-compatible endpoint and model first.")
                }
                val content =
                    executeResponseRequest(
                        config = config,
                        useStructuredOutput = true,
                        initialIncludeReasoning = true,
                    ) { includeTemperature, includeReasoning, responseFormat ->
                        buildResponsesRequestJson(
                            config = config,
                            imageBase64 = imageBase64,
                            includeTemperature = includeTemperature,
                            includeReasoning = includeReasoning,
                            responseFormat = responseFormat,
                        )
                    }
                Result.success(content)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }

        fun cancelActiveRequest() {
            activeCall?.cancel()
            activeCall = null
        }

        private suspend fun executeResponseRequest(
            config: OpenAiCompatibleConfig,
            initialIncludeTemperature: Boolean = true,
            initialIncludeReasoning: Boolean = false,
            allowEmptyContent: Boolean = false,
            useStructuredOutput: Boolean = false,
            buildPayload: (
                includeTemperature: Boolean,
                includeReasoning: Boolean,
                responseFormat: ResponseFormat,
            ) -> String,
        ): String {
            var includeTemperature = initialIncludeTemperature
            var includeReasoning = initialIncludeReasoning
            var responseFormat = if (useStructuredOutput) ResponseFormat.JSON_SCHEMA else ResponseFormat.NONE
            var badRequestRetryCount = 0
            var transientRetryCount = 0
            while (true) {
                val payload = buildPayload(includeTemperature, includeReasoning, responseFormat)
                val request =
                    Request
                        .Builder()
                        .url(config.responsesEndpoint)
                        .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                        .applyAuthorization(config.apiKey)
                        .header("Accept", "application/json")
                        .build()

                val response = execute(request)
                val isSuccessful = response.isSuccessful
                val code = response.code
                val retryAfterHeader = response.header("Retry-After")
                val body = response.use { it.body?.string().orEmpty() }

                if (isSuccessful) {
                    return parseResponsesContent(body, allowEmptyContent = allowEmptyContent)
                }

                if (code == 400 && badRequestRetryCount < MAX_RESPONSE_REQUEST_RETRIES) {
                    var adjustedPayload = false
                    val lowerError = body.lowercase()
                    if (includeTemperature && lowerError.contains("temperature")) {
                        includeTemperature = false
                        adjustedPayload = true
                    }
                    if (!adjustedPayload &&
                        includeReasoning &&
                        (lowerError.contains("reasoning") || lowerError.contains("effort"))
                    ) {
                        includeReasoning = false
                        adjustedPayload = true
                    }
                    if (!adjustedPayload) {
                        val simplerFormat = responseFormat.simpler()
                        if (simplerFormat != responseFormat) {
                            responseFormat = simplerFormat
                            adjustedPayload = true
                        }
                    }
                    if (adjustedPayload) {
                        badRequestRetryCount++
                        continue
                    }
                }

                if (isTransientServerError(code) && transientRetryCount < MAX_TRANSIENT_SERVER_RETRIES) {
                    val delayMs = computeTransientRetryDelayMs(transientRetryCount, retryAfterHeader)
                    val detail = extractErrorMessage(body).orEmpty()
                    Timber.w(
                        "OpenAI-compatible POST %s (model=%s) returned HTTP %d (%s); retrying in %d ms (%d/%d)",
                        config.responsesEndpoint,
                        config.modelId.trim(),
                        code,
                        detail.ifEmpty { "no error detail" },
                        delayMs,
                        transientRetryCount + 1,
                        MAX_TRANSIENT_SERVER_RETRIES,
                    )
                    transientRetryCount++
                    retryDelay(delayMs)
                    continue
                }

                val exception = buildHttpException(code, body)
                Timber.w(
                    "OpenAI-compatible POST %s (model=%s) failed: %s",
                    config.responsesEndpoint,
                    config.modelId.trim(),
                    exception.message,
                )
                throw exception
            }
        }

        private suspend fun execute(request: Request): Response {
            val call = client.newCall(request)
            activeCall = call
            return suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(
                            call: Call,
                            e: IOException,
                        ) {
                            if (activeCall === call) activeCall = null
                            if (continuation.isActive) {
                                continuation.resumeWithException(e)
                            }
                        }

                        override fun onResponse(
                            call: Call,
                            response: Response,
                        ) {
                            if (activeCall === call) activeCall = null
                            if (continuation.isActive) {
                                continuation.resume(response)
                            } else {
                                response.close()
                            }
                        }
                    },
                )
            }
        }

        private fun Request.Builder.applyAuthorization(apiKey: String): Request.Builder {
            val rawKey = apiKey.trim()
            val token =
                if (rawKey.startsWith("Bearer ", ignoreCase = true)) {
                    rawKey.substring(7).trim()
                } else {
                    rawKey
                }
            if (token.isNotEmpty()) {
                header("Authorization", "Bearer $token")
            }
            return this
        }

        private fun buildHttpException(
            code: Int,
            body: String,
        ): OpenAiCompatibleApiException {
            val detail = extractErrorMessage(body) ?: body.trim().take(MAX_ERROR_BODY_CHARS).takeIf { it.isNotEmpty() }
            val message =
                if (detail != null) {
                    "HTTP $code: $detail"
                } else {
                    "HTTP $code from OpenAI-compatible endpoint."
                }
            return OpenAiCompatibleApiException(message = message, httpCode = code)
        }

        companion object {
            private const val REMOTE_READ_TIMEOUT_SECONDS = 180L
            private const val DEFAULT_TEMPERATURE = 0.1
            private const val MAX_ERROR_BODY_CHARS = 300
            private const val MAX_RESPONSE_REQUEST_RETRIES = 5
            private const val MAX_TRANSIENT_SERVER_RETRIES = 2
            private const val INITIAL_TRANSIENT_RETRY_DELAY_MS = 1_000L
            private const val MAX_RETRY_AFTER_MS = 5_000L
            internal const val TEXT_TEST_MAX_TOKENS = 128
            internal const val TEXT_TEST_PROMPT = "Reply with OK."
            private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

            internal fun isTransientServerError(code: Int): Boolean = code == 502 || code == 503 || code == 504

            internal fun computeTransientRetryDelayMs(
                attemptIndex: Int,
                retryAfterHeader: String?,
            ): Long {
                val retryAfterSeconds = retryAfterHeader?.trim()?.toLongOrNull()
                if (retryAfterSeconds != null && retryAfterSeconds >= 0L) {
                    return (retryAfterSeconds * 1_000L).coerceIn(INITIAL_TRANSIENT_RETRY_DELAY_MS, MAX_RETRY_AFTER_MS)
                }
                val multiplier = 1L shl attemptIndex.coerceIn(0, 4)
                return (INITIAL_TRANSIENT_RETRY_DELAY_MS * multiplier).coerceAtMost(MAX_RETRY_AFTER_MS)
            }

            private fun buildTextConfig(
                format: ResponseFormat,
                existingCategories: List<String> = emptyList(),
            ): JsonObject? {
                val formatObj =
                    when (format) {
                        ResponseFormat.JSON_SCHEMA ->
                            JsonObject().apply {
                                addProperty("type", "json_schema")
                                addProperty("name", RecipeResponseSchema.NAME)
                                addProperty("strict", true)
                                add("schema", RecipeResponseSchema.buildSchema(existingCategories))
                            }
                        ResponseFormat.JSON_OBJECT ->
                            JsonObject().apply { addProperty("type", "json_object") }
                        ResponseFormat.NONE -> null
                    } ?: return null

                return JsonObject().apply { add("format", formatObj) }
            }

            internal fun buildResponsesRequestJson(
                config: OpenAiCompatibleConfig,
                imageBase64: String,
                includeTemperature: Boolean = true,
                includeReasoning: Boolean = true,
                responseFormat: ResponseFormat = ResponseFormat.JSON_SCHEMA,
                existingCategories: List<String> = emptyList(),
            ): String {
                val userContent = JsonArray()
                userContent.add(
                    JsonObject().apply {
                        addProperty("type", "input_text")
                        addProperty("text", RecipeJsonGrammar.buildUserPrompt(existingCategories))
                    },
                )
                userContent.add(
                    JsonObject().apply {
                        addProperty("type", "input_image")
                        addProperty("image_url", "data:image/jpeg;base64,$imageBase64")
                    },
                )

                val input = JsonArray()
                input.add(
                    JsonObject().apply {
                        addProperty("role", "user")
                        add("content", userContent)
                    },
                )

                return JsonObject()
                    .apply {
                        addProperty("model", config.modelId.trim())
                        addProperty("instructions", RecipeJsonGrammar.SYSTEM_PROMPT)
                        if (includeTemperature) {
                            addProperty("temperature", DEFAULT_TEMPERATURE)
                        }
                        if (includeReasoning) {
                            val effort = if (config.thinkingEnabled) config.thinkingEffort.apiValue else "none"
                            add("reasoning", JsonObject().apply { addProperty("effort", effort) })
                        }
                        addProperty("stream", false)
                        buildTextConfig(responseFormat, existingCategories)?.let { add("text", it) }
                        add("input", input)
                    }.toString()
            }

            internal fun buildTextResponsesRequestJson(
                config: OpenAiCompatibleConfig,
                maxOutputTokens: Int = TEXT_TEST_MAX_TOKENS,
                includeTemperature: Boolean = false,
            ): String {
                val userContent = JsonArray()
                userContent.add(
                    JsonObject().apply {
                        addProperty("type", "input_text")
                        addProperty("text", TEXT_TEST_PROMPT)
                    },
                )

                val input = JsonArray()
                input.add(
                    JsonObject().apply {
                        addProperty("role", "user")
                        add("content", userContent)
                    },
                )

                return JsonObject()
                    .apply {
                        addProperty("model", config.modelId.trim())
                        if (includeTemperature) {
                            addProperty("temperature", DEFAULT_TEMPERATURE)
                        }
                        addProperty("max_output_tokens", maxOutputTokens)
                        addProperty("stream", false)
                        add("input", input)
                    }.toString()
            }

            internal fun parseModelIds(body: String): List<String> = parseModelInfos(body).map { it.id }

            internal fun parseModelInfos(body: String): List<OpenAiModelInfo> {
                val parsed =
                    try {
                        JsonParser.parseString(body)
                    } catch (e: Exception) {
                        throw OpenAiCompatibleApiException(
                            message = "Endpoint returned a non-JSON model list.",
                            isProtocolError = true,
                        ).apply { initCause(e) }
                    }
                if (parsed == null || parsed.isJsonNull) {
                    throw OpenAiCompatibleApiException(
                        message = "Endpoint returned an empty model list.",
                        isProtocolError = true,
                    )
                }

                val array =
                    when {
                        parsed.isJsonArray -> parsed.asJsonArray
                        parsed.isJsonObject -> {
                            val data = parsed.asJsonObject.get("data")
                            if (data != null && data.isJsonArray) {
                                data.asJsonArray
                            } else {
                                null
                            }
                        }
                        else -> null
                    } ?: throw OpenAiCompatibleApiException(
                        message = extractErrorMessage(body) ?: "Endpoint did not return a model list.",
                        isProtocolError = true,
                    )

                val infosById = linkedMapOf<String, OpenAiModelInfo>()
                array.forEach { element ->
                    val info = parseModelInfo(element) ?: return@forEach
                    val existing = infosById[info.id]
                    if (existing == null || (existing.supportsReasoningEffort == null && info.supportsReasoningEffort != null)) {
                        infosById[info.id] = info
                    }
                }
                if (array.size() > 0 && infosById.isEmpty()) {
                    throw OpenAiCompatibleApiException(
                        message = "Endpoint model list contained no model IDs.",
                        isProtocolError = true,
                    )
                }
                return infosById.values.sortedBy { it.id }
            }

            private fun parseModelInfo(element: JsonElement?): OpenAiModelInfo? {
                if (element == null || element.isJsonNull) return null
                if (element.isJsonPrimitive) {
                    val id = element.asString.takeIf { it.isNotBlank() } ?: return null
                    return OpenAiModelInfo(id = id)
                }
                if (element.isJsonObject) {
                    val obj = element.asJsonObject
                    val id =
                        obj
                            .get("id")
                            ?.takeIf { it.isJsonPrimitive }
                            ?.asString
                            ?.takeIf { it.isNotBlank() }
                            ?: obj
                                .get("name")
                                ?.takeIf { it.isJsonPrimitive }
                                ?.asString
                                ?.takeIf { it.isNotBlank() }
                            ?: return null
                    val supportsReasoningEffort = parseSupportsReasoningEffort(obj, id)
                    return OpenAiModelInfo(id = id, supportsReasoningEffort = supportsReasoningEffort)
                }
                return null
            }

            private fun parseSupportsReasoningEffort(
                obj: JsonObject,
                modelId: String,
            ): Boolean? {
                val supportedParams = obj.get("supported_parameters")
                if (supportedParams == null || !supportedParams.isJsonArray) return null
                val params =
                    supportedParams.asJsonArray
                        .mapNotNull { it?.takeIf { el -> el.isJsonPrimitive }?.asString?.lowercase() }
                        .toSet()
                if (params.isEmpty()) return null
                if ("reasoning" in params || "reasoning_effort" in params) {
                    return true
                }
                val lowerId = modelId.lowercase()
                if (lowerId.endsWith("/free") || lowerId.endsWith("/auto")) {
                    return null
                }
                return false
            }

            internal fun parseResponsesContent(
                body: String,
                allowEmptyContent: Boolean = false,
            ): String {
                val parsed =
                    try {
                        JsonParser.parseString(body)
                    } catch (e: Exception) {
                        throw OpenAiCompatibleApiException(
                            message = "API returned a non-JSON response.",
                            isProtocolError = true,
                        ).apply { initCause(e) }
                    }
                if (parsed != null && parsed.isJsonObject) {
                    val root = parsed.asJsonObject
                    val output = root.get("output")
                    val outputTextField =
                        root
                            .get("output_text")
                            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                            ?.asString
                    val isResponseObject =
                        root
                            .get("object")
                            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                            ?.asString == "response"
                    val hasResponsesEnvelope =
                        (output != null && output.isJsonArray) || isResponseObject || outputTextField != null

                    var refusalText: String? = null
                    if (output != null && output.isJsonArray) {
                        val collected = StringBuilder()
                        output.asJsonArray.forEach { item ->
                            if (item != null && item.isJsonObject) {
                                val itemObj = item.asJsonObject
                                val itemType =
                                    itemObj
                                        .get("type")
                                        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                                        ?.asString
                                if (itemType == null || itemType == "message") {
                                    val content = itemObj.get("content")
                                    val extracted = extractOutputContentText(content)
                                    if (extracted != null) {
                                        collected.append(extracted)
                                    }
                                    if (refusalText == null) {
                                        refusalText = extractOutputRefusalText(content)
                                    }
                                }
                            }
                        }
                        if (collected.toString().isNotBlank()) {
                            return collected.toString()
                        }
                    }

                    if (!outputTextField.isNullOrBlank()) {
                        return outputTextField
                    }
                    if (!refusalText.isNullOrBlank()) {
                        throw OpenAiCompatibleApiException("Model refused to extract the recipe: $refusalText")
                    }

                    val errorMessage = extractErrorMessage(body)
                    if (!errorMessage.isNullOrBlank()) {
                        throw OpenAiCompatibleApiException(errorMessage)
                    }

                    if (hasResponsesEnvelope) {
                        val finishReason =
                            root
                                .get("incomplete_details")
                                ?.takeIf { it.isJsonObject }
                                ?.asJsonObject
                                ?.get("reason")
                                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                                ?.asString
                        // A structurally valid Responses API payload with no text means the model
                        // was called successfully. Reasoning models can finish without a visible
                        // answer; that is not evidence of a non-OpenAI endpoint or an invalid key.
                        if (allowEmptyContent) return ""
                        throw OpenAiCompatibleApiException(
                            message =
                                if (finishReason == "max_output_tokens") {
                                    "Model returned no text: the response length limit was reached before the answer."
                                } else {
                                    "Model returned no text: the response contained no assistant content."
                                },
                            isEmptyContent = true,
                            finishReason = finishReason,
                        )
                    }
                }
                throw OpenAiCompatibleApiException(
                    message = "API response did not contain assistant content.",
                    isProtocolError = true,
                )
            }

            private fun extractOutputContentText(element: JsonElement?): String? {
                if (element == null || element.isJsonNull) return null
                if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                    return element.asString
                }
                if (element.isJsonArray) {
                    return element.asJsonArray
                        .mapNotNull { part ->
                            if (part == null || part.isJsonNull) {
                                null
                            } else if (part.isJsonPrimitive && part.asJsonPrimitive.isString) {
                                part.asString
                            } else if (part.isJsonObject) {
                                val obj = part.asJsonObject
                                val partType =
                                    obj
                                        .get("type")
                                        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                                        ?.asString
                                if (partType == null || partType == "output_text" || partType == "text") {
                                    obj
                                        .get("text")
                                        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                                        ?.asString
                                } else {
                                    null
                                }
                            } else {
                                null
                            }
                        }.joinToString("")
                        .takeIf { it.isNotBlank() }
                }
                if (element.isJsonObject) {
                    val obj = element.asJsonObject
                    return obj
                        .get("text")
                        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                        ?.asString
                }
                return null
            }

            private fun extractOutputRefusalText(element: JsonElement?): String? {
                if (element == null || !element.isJsonArray) return null
                return element.asJsonArray.firstNotNullOfOrNull { part ->
                    if (part == null || !part.isJsonObject) {
                        null
                    } else {
                        val obj = part.asJsonObject
                        val partType =
                            obj
                                .get("type")
                                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                                ?.asString
                        if (partType == "refusal") {
                            obj
                                .get("refusal")
                                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                                ?.asString
                                ?.takeIf { it.isNotBlank() }
                                ?: obj
                                    .get("text")
                                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                                    ?.asString
                                    ?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                    }
                }
            }

            internal fun extractErrorMessage(body: String): String? {
                val parsed = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return null
                if (!parsed.isJsonObject) return null
                val root = parsed.asJsonObject
                val error = root.get("error")
                if (error != null && error.isJsonObject) {
                    val errorObj = error.asJsonObject
                    val message =
                        errorObj
                            .get("message")
                            ?.takeIf { it.isJsonPrimitive }
                            ?.asString
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() }
                    val metadataDetail = extractErrorMetadataDetail(errorObj.get("metadata"))
                    return when {
                        message != null &&
                            metadataDetail != null &&
                            !message.contains(metadataDetail, ignoreCase = true) ->
                            "$message ($metadataDetail)"
                        message != null -> message
                        metadataDetail != null -> metadataDetail
                        else -> null
                    }
                }
                if (error != null && error.isJsonPrimitive) {
                    return error.asString.trim().takeIf { it.isNotEmpty() }
                }
                val message = root.get("message")
                if (message != null && message.isJsonPrimitive) {
                    return message.asString.trim().takeIf { it.isNotEmpty() }
                }
                val detail = root.get("detail")
                if (detail != null && detail.isJsonPrimitive) {
                    return detail.asString.trim().takeIf { it.isNotEmpty() }
                }
                return null
            }

            private fun extractErrorMetadataDetail(metadata: JsonElement?): String? {
                if (metadata == null || !metadata.isJsonObject) return null
                val metaObj = metadata.asJsonObject
                val providerName =
                    metaObj
                        .get("provider_name")
                        ?.takeIf { it.isJsonPrimitive }
                        ?.asString
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                val rawValue =
                    metaObj
                        .get("raw")
                        ?.takeIf { it.isJsonPrimitive }
                        ?.asString
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                val rawDetail =
                    rawValue
                        ?.let { extractErrorMessage(it) ?: it }
                        ?.trim()
                        ?.take(MAX_ERROR_BODY_CHARS)
                        ?.takeIf { it.isNotEmpty() }
                return when {
                    providerName != null && rawDetail != null -> "$providerName: $rawDetail"
                    rawDetail != null -> rawDetail
                    providerName != null -> providerName
                    else -> null
                }
            }
        }
    }
