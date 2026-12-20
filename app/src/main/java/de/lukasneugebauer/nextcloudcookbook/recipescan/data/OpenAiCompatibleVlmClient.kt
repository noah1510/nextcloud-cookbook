package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeJsonGrammar
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeResponseSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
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

/** How strictly a chat request constrains the model to structured JSON output. */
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
 * - `POST {baseUrl}/chat/completions` with a base64 image data URL for vision extraction
 */
@Singleton
class OpenAiCompatibleVlmClient
    @Inject
    constructor(
        okHttpClient: OkHttpClient,
    ) {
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
                        throw buildHttpException(resp.code, body)
                    }
                    Result.success(parseModelIds(body))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }

        suspend fun extractRecipeJson(
            config: OpenAiCompatibleConfig,
            imageBase64: String,
        ): String {
            if (!config.isConfigured) {
                throw OpenAiCompatibleApiException("Configure an OpenAI-compatible endpoint and model first.")
            }

            return executeChatRequest(
                config = config,
                useStructuredOutput = true,
            ) { _, includeTemperature, responseFormat ->
                buildChatRequestJson(
                    config = config,
                    imageBase64 = imageBase64,
                    includeTemperature = includeTemperature,
                    responseFormat = responseFormat,
                )
            }
        }

        /**
         * Sends a minimal text-only chat request to verify that the configured API key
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
                    executeChatRequest(
                        config = config,
                        initialIncludeTemperature = false,
                        allowEmptyContent = true,
                    ) { useMaxCompletionTokens, includeTemperature, _ ->
                        buildTextChatRequestJson(
                            config = config,
                            maxTokens = maxTokens,
                            useMaxCompletionTokens = useMaxCompletionTokens,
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
                    executeChatRequest(
                        config = config,
                        useStructuredOutput = true,
                    ) { _, includeTemperature, responseFormat ->
                        buildChatRequestJson(
                            config = config,
                            imageBase64 = imageBase64,
                            includeTemperature = includeTemperature,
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

        private suspend fun executeChatRequest(
            config: OpenAiCompatibleConfig,
            initialIncludeTemperature: Boolean = true,
            allowEmptyContent: Boolean = false,
            useStructuredOutput: Boolean = false,
            buildPayload: (
                useMaxCompletionTokens: Boolean,
                includeTemperature: Boolean,
                responseFormat: ResponseFormat,
            ) -> String,
        ): String {
            var useMaxCompletionTokens = false
            var includeTemperature = initialIncludeTemperature
            var responseFormat = if (useStructuredOutput) ResponseFormat.JSON_SCHEMA else ResponseFormat.NONE
            var retryCount = 0
            while (true) {
                val payload = buildPayload(useMaxCompletionTokens, includeTemperature, responseFormat)
                val request =
                    Request
                        .Builder()
                        .url(config.chatCompletionsEndpoint)
                        .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                        .applyAuthorization(config.apiKey)
                        .header("Accept", "application/json")
                        .build()

                val response = execute(request)
                val isSuccessful = response.isSuccessful
                val code = response.code
                val body = response.use { it.body?.string().orEmpty() }

                if (isSuccessful) {
                    return parseChatCompletionContent(body, allowEmptyContent = allowEmptyContent)
                }

                if (code == 400 && retryCount < MAX_CHAT_REQUEST_RETRIES) {
                    var adjustedPayload = false
                    val lowerError = body.lowercase()
                    if (!useMaxCompletionTokens &&
                        lowerError.contains("max_tokens") &&
                        (lowerError.contains("max_completion_tokens") || lowerError.contains("unsupported"))
                    ) {
                        useMaxCompletionTokens = true
                        adjustedPayload = true
                    }
                    if (includeTemperature && lowerError.contains("temperature")) {
                        includeTemperature = false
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
                        retryCount++
                        continue
                    }
                }

                throw buildHttpException(code, body)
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
            private const val MAX_CHAT_REQUEST_RETRIES = 4
            internal const val TEXT_TEST_MAX_TOKENS = 128
            internal const val TEXT_TEST_PROMPT = "Reply with OK."
            private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

            private fun buildResponseFormat(format: ResponseFormat): JsonObject? =
                when (format) {
                    ResponseFormat.JSON_SCHEMA ->
                        JsonObject().apply {
                            addProperty("type", "json_schema")
                            add(
                                "json_schema",
                                JsonObject().apply {
                                    addProperty("name", RecipeResponseSchema.NAME)
                                    addProperty("strict", true)
                                    add("schema", RecipeResponseSchema.schema)
                                },
                            )
                        }
                    ResponseFormat.JSON_OBJECT ->
                        JsonObject().apply { addProperty("type", "json_object") }
                    ResponseFormat.NONE -> null
                }

            internal fun buildChatRequestJson(
                config: OpenAiCompatibleConfig,
                imageBase64: String,
                includeTemperature: Boolean = true,
                responseFormat: ResponseFormat = ResponseFormat.JSON_SCHEMA,
            ): String {
                val messages = JsonArray()
                messages.add(
                    JsonObject().apply {
                        addProperty("role", "system")
                        addProperty("content", RecipeJsonGrammar.SYSTEM_PROMPT)
                    },
                )

                val userContent = JsonArray()
                userContent.add(
                    JsonObject().apply {
                        addProperty("type", "text")
                        addProperty("text", RecipeJsonGrammar.USER_PROMPT)
                    },
                )
                userContent.add(
                    JsonObject().apply {
                        addProperty("type", "image_url")
                        add(
                            "image_url",
                            JsonObject().apply {
                                addProperty("url", "data:image/jpeg;base64,$imageBase64")
                            },
                        )
                    },
                )
                messages.add(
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
                        addProperty("stream", false)
                        buildResponseFormat(responseFormat)?.let { add("response_format", it) }
                        add("messages", messages)
                    }.toString()
            }

            internal fun buildTextChatRequestJson(
                config: OpenAiCompatibleConfig,
                maxTokens: Int = TEXT_TEST_MAX_TOKENS,
                useMaxCompletionTokens: Boolean = false,
                includeTemperature: Boolean = true,
            ): String {
                val messages = JsonArray()
                messages.add(
                    JsonObject().apply {
                        addProperty("role", "user")
                        addProperty("content", TEXT_TEST_PROMPT)
                    },
                )

                return JsonObject()
                    .apply {
                        addProperty("model", config.modelId.trim())
                        if (includeTemperature) {
                            addProperty("temperature", DEFAULT_TEMPERATURE)
                        }
                        addProperty(
                            if (useMaxCompletionTokens) "max_completion_tokens" else "max_tokens",
                            maxTokens,
                        )
                        addProperty("stream", false)
                        add("messages", messages)
                    }.toString()
            }

            internal fun parseModelIds(body: String): List<String> {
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

                val ids = array.mapNotNull { element -> parseModelId(element) }.distinct().sorted()
                if (array.size() > 0 && ids.isEmpty()) {
                    throw OpenAiCompatibleApiException(
                        message = "Endpoint model list contained no model IDs.",
                        isProtocolError = true,
                    )
                }
                return ids
            }

            private fun parseModelId(element: JsonElement?): String? {
                if (element == null || element.isJsonNull) return null
                if (element.isJsonPrimitive) {
                    return element.asString.takeIf { it.isNotBlank() }
                }
                if (element.isJsonObject) {
                    val obj = element.asJsonObject
                    val id = obj.get("id")?.takeIf { it.isJsonPrimitive }?.asString
                    if (!id.isNullOrBlank()) return id
                    val name = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString
                    if (!name.isNullOrBlank()) return name
                }
                return null
            }

            internal fun parseChatCompletionContent(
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
                    val choices = root.get("choices")
                    if (choices != null && choices.isJsonArray) {
                        val firstChoice = choices.asJsonArray.firstOrNull()
                        if (firstChoice != null && firstChoice.isJsonObject) {
                            val choice = firstChoice.asJsonObject
                            val message = choice.get("message")
                            if (message != null && message.isJsonObject) {
                                val messageObj = message.asJsonObject
                                val text = extractContentText(messageObj.get("content"))
                                if (!text.isNullOrBlank()) return text
                                val refusal = messageObj.get("refusal")
                                if (refusal != null && refusal.isJsonPrimitive && refusal.asString.isNotBlank()) {
                                    throw OpenAiCompatibleApiException("Model refused to extract the recipe: ${refusal.asString}")
                                }
                                val finishReason =
                                    choice
                                        .get("finish_reason")
                                        ?.takeIf { it.isJsonPrimitive }
                                        ?.asString
                                // A structurally valid Chat Completions response with no text means
                                // the model was called successfully. Reasoning models can finish
                                // without a visible answer; that is not evidence of a non-OpenAI
                                // endpoint or an invalid API key.
                                if (allowEmptyContent) return ""
                                throw OpenAiCompatibleApiException(
                                    message =
                                        if (finishReason == "length") {
                                            "Model returned no text: the response length limit was reached before the answer."
                                        } else {
                                            "Model returned no text: the response contained no assistant content."
                                        },
                                    isEmptyContent = true,
                                    finishReason = finishReason,
                                )
                            }
                        }
                    }
                    val errorMessage = extractErrorMessage(body)
                    if (!errorMessage.isNullOrBlank()) {
                        throw OpenAiCompatibleApiException(errorMessage)
                    }
                }
                throw OpenAiCompatibleApiException(
                    message = "API response did not contain assistant content.",
                    isProtocolError = true,
                )
            }

            private fun extractContentText(element: JsonElement?): String? {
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
                                val text = part.asJsonObject.get("text")
                                if (text != null && text.isJsonPrimitive) text.asString else null
                            } else {
                                null
                            }
                        }.joinToString("")
                        .takeIf { it.isNotBlank() }
                }
                if (element.isJsonObject) {
                    val text = element.asJsonObject.get("text")
                    if (text != null && text.isJsonPrimitive) return text.asString
                }
                return null
            }

            internal fun extractErrorMessage(body: String): String? {
                val parsed = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return null
                if (!parsed.isJsonObject) return null
                val root = parsed.asJsonObject
                val error = root.get("error")
                if (error != null && error.isJsonObject) {
                    val message = error.asJsonObject.get("message")
                    if (message != null && message.isJsonPrimitive) return message.asString
                }
                if (error != null && error.isJsonPrimitive) {
                    return error.asString
                }
                val message = root.get("message")
                if (message != null && message.isJsonPrimitive) return message.asString
                val detail = root.get("detail")
                if (detail != null && detail.isJsonPrimitive) return detail.asString
                return null
            }
        }
    }
