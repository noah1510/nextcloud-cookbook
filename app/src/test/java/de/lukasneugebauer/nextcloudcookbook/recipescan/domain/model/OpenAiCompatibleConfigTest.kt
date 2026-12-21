package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import com.google.gson.JsonParser
import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.util.UiText
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiCompatibleApiException
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiCompatibleVlmClient
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiConfigurationDiagnostics
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.ResponseFormat
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmImagePreprocessor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeResponseSchema
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.ScannedRecipeParser
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock

class OpenAiCompatibleConfigTest {
    @Test
    fun `normalizes endpoint base urls with and without api path`() {
        assertEquals(
            "https://api.openai.com/v1",
            OpenAiCompatibleConfig.normalizeBaseUrl("https://api.openai.com"),
        )
        assertEquals(
            "https://api.openai.com/v1",
            OpenAiCompatibleConfig.normalizeBaseUrl("  https://api.openai.com/v1/  "),
        )
        assertEquals(
            "https://openrouter.ai/api/v1",
            OpenAiCompatibleConfig.normalizeBaseUrl("https://openrouter.ai/api/v1/responses"),
        )
        assertEquals(
            "https://openrouter.ai/api/v1",
            OpenAiCompatibleConfig.normalizeBaseUrl("https://openrouter.ai/api/v1/chat/completions"),
        )
        assertEquals(
            "http://192.168.1.10:1234/v1",
            OpenAiCompatibleConfig.normalizeBaseUrl("http://192.168.1.10:1234/v1/models"),
        )
        assertEquals(
            "http://localhost:11434/v1",
            OpenAiCompatibleConfig.normalizeBaseUrl("http://localhost:11434"),
        )
    }

    @Test
    fun `validates http urls and builds api endpoints`() {
        assertTrue(OpenAiCompatibleConfig.validateBaseUrl("https://api.openai.com/v1"))
        assertTrue(OpenAiCompatibleConfig.validateBaseUrl("http://localhost:1234"))
        assertFalse(OpenAiCompatibleConfig.validateBaseUrl(""))
        assertFalse(OpenAiCompatibleConfig.validateBaseUrl("ftp://example.com/v1"))
        assertFalse(OpenAiCompatibleConfig.validateBaseUrl("not a url"))

        val config =
            OpenAiCompatibleConfig(
                baseUrl = "https://api.openai.com",
                apiKey = "sk-test",
                modelId = "gpt-4o-mini",
            )
        assertTrue(config.isConfigured)
        assertEquals("https://api.openai.com/v1/models", config.modelsEndpoint)
        assertEquals("https://api.openai.com/v1/responses", config.responsesEndpoint)
        assertFalse(config.copy(modelId = "").isConfigured)
        assertFalse(config.copy(baseUrl = "").isConfigured)
    }

    @Test
    fun `parses model ids from openai compatible model list responses`() {
        val response =
            """
            {
              "object": "list",
              "data": [
                {"id": "gpt-4o-mini", "object": "model"},
                {"id": "gpt-4o", "object": "model"},
                {"id": "gpt-4o-mini", "object": "model"}
              ]
            }
            """.trimIndent()

        assertEquals(
            listOf("gpt-4o", "gpt-4o-mini"),
            OpenAiCompatibleVlmClient.parseModelIds(response),
        )
        assertEquals(
            listOf("local-model"),
            OpenAiCompatibleVlmClient.parseModelIds("""[{"id":"local-model"}]"""),
        )
    }

    @Test
    fun `parses optional reasoning effort capabilities from model list responses`() {
        val response =
            """
            {
              "object": "list",
              "data": [
                {"id": "openai/o4-mini", "supported_parameters": ["temperature", "reasoning"]},
                {"id": "openai/gpt-4o-mini", "supported_parameters": ["temperature", "max_tokens"]},
                {"id": "openrouter/free", "supported_parameters": ["temperature"]},
                {"id": "plain-openai-model"}
              ]
            }
            """.trimIndent()

        val infos = OpenAiCompatibleVlmClient.parseModelInfos(response).associateBy { it.id }
        assertEquals(true, infos["openai/o4-mini"]?.supportsReasoningEffort)
        assertEquals(false, infos["openai/gpt-4o-mini"]?.supportsReasoningEffort)
        assertEquals(null, infos["openrouter/free"]?.supportsReasoningEffort)
        assertEquals(null, infos["plain-openai-model"]?.supportsReasoningEffort)
    }

    @Test
    fun `parses responses api output text parts and top level output_text`() {
        val outputArrayResponse =
            """
            {
              "id": "resp_123",
              "object": "response",
              "output": [
                {"type": "reasoning", "id": "rs_1", "summary": []},
                {
                  "type": "message",
                  "role": "assistant",
                  "content": [
                    {"type": "output_text", "text": "{\"name\":"},
                    {"type": "output_text", "text": "\"Soup\"}"}
                  ]
                }
              ]
            }
            """.trimIndent()
        assertEquals(
            "{\"name\":\"Soup\"}",
            OpenAiCompatibleVlmClient.parseResponsesContent(outputArrayResponse),
        )

        val topLevelOutputTextResponse =
            """
            {
              "id": "resp_456",
              "object": "response",
              "output_text": "{\"name\":\"Soup\"}"
            }
            """.trimIndent()
        assertEquals(
            "{\"name\":\"Soup\"}",
            OpenAiCompatibleVlmClient.parseResponsesContent(topLevelOutputTextResponse),
        )
    }

    @Test
    fun `surfaces refusal messages from responses api output`() {
        val refusalResponse =
            """
            {
              "id": "resp_refusal",
              "object": "response",
              "output": [
                {
                  "type": "message",
                  "role": "assistant",
                  "content": [
                    {"type": "refusal", "refusal": "Cannot process image"}
                  ]
                }
              ]
            }
            """.trimIndent()

        val exception =
            assertThrows(OpenAiCompatibleApiException::class.java) {
                OpenAiCompatibleVlmClient.parseResponsesContent(refusalResponse)
            }
        assertEquals("Model refused to extract the recipe: Cannot process image", exception.message)
    }

    @Test
    fun `surfaces api error messages from failed responses`() {
        val exception =
            assertThrows(OpenAiCompatibleApiException::class.java) {
                OpenAiCompatibleVlmClient.parseResponsesContent(
                    """{"error":{"message":"Incorrect API key provided"}}""",
                )
            }
        assertEquals("Incorrect API key provided", exception.message)

        val envelopeErrorException =
            assertThrows(OpenAiCompatibleApiException::class.java) {
                OpenAiCompatibleVlmClient.parseResponsesContent(
                    """{"object":"response","output":[],"error":{"message":"Model error"}}""",
                )
            }
        assertEquals("Model error", envelopeErrorException.message)
    }

    @Test
    fun `builds a text-only responses payload for API key validation`() {
        val config =
            OpenAiCompatibleConfig(
                baseUrl = "https://api.openai.com",
                apiKey = "sk-test",
                modelId = "gpt-4o-mini",
            )
        val payload =
            OpenAiCompatibleVlmClient.buildTextResponsesRequestJson(
                config = config,
                maxOutputTokens = 16,
                includeTemperature = false,
            )
        val root = JsonParser.parseString(payload).asJsonObject

        assertEquals("gpt-4o-mini", root.get("model").asString)
        assertEquals(16, root.get("max_output_tokens").asInt)
        assertFalse(root.has("max_tokens"))
        assertFalse(root.has("temperature"))
        assertFalse(root.get("stream").asBoolean)

        val message = root.getAsJsonArray("input").single().asJsonObject
        assertEquals("user", message.get("role").asString)
        val contentPart = message.getAsJsonArray("content").single().asJsonObject
        assertEquals("input_text", contentPart.get("type").asString)
        assertEquals(OpenAiCompatibleVlmClient.TEXT_TEST_PROMPT, contentPart.get("text").asString)
    }

    @Test
    fun `builds a vision responses payload with strict structured output and no token limit`() {
        val config =
            OpenAiCompatibleConfig(
                baseUrl = "https://api.openai.com",
                apiKey = "sk-test",
                modelId = "  gpt-4o-mini  ",
            )
        val payload =
            OpenAiCompatibleVlmClient.buildResponsesRequestJson(
                config = config,
                imageBase64 = "QUJD",
                includeTemperature = false,
            )
        val root = JsonParser.parseString(payload).asJsonObject

        assertEquals("gpt-4o-mini", root.get("model").asString)
        assertTrue(root.get("instructions").asString.isNotBlank())
        assertFalse(root.has("temperature"))
        assertFalse(root.has("max_output_tokens"))
        assertFalse(root.has("max_tokens"))
        assertFalse(root.has("max_completion_tokens"))
        assertFalse(root.get("stream").asBoolean)
        assertEquals("none", root.getAsJsonObject("reasoning").get("effort").asString)

        val textFormat = root.getAsJsonObject("text").getAsJsonObject("format")
        assertEquals("json_schema", textFormat.get("type").asString)
        assertEquals("recipe", textFormat.get("name").asString)
        assertTrue(textFormat.get("strict").asBoolean)
        assertTrue(textFormat.has("schema"))

        val userMessage = root.getAsJsonArray("input").single().asJsonObject
        assertEquals("user", userMessage.get("role").asString)
        val userContent = userMessage.getAsJsonArray("content")
        val textPart = userContent.get(0).asJsonObject
        assertEquals("input_text", textPart.get("type").asString)

        val imagePart = userContent.get(1).asJsonObject
        assertEquals("input_image", imagePart.get("type").asString)
        assertEquals(
            "data:image/jpeg;base64,QUJD",
            imagePart.get("image_url").asString,
        )
    }

    @Test
    fun `recipe schema matches the fields required by the recipe parser`() {
        val schema = RecipeResponseSchema.schema
        assertEquals("object", schema.get("type").asString)
        assertFalse(schema.get("additionalProperties").asBoolean)

        val required = schema.getAsJsonArray("required").map { it.asString }
        val properties = schema.getAsJsonObject("properties")
        assertEquals(11, required.size)
        assertEquals(required.toSet(), properties.keySet())

        listOf("name", "description", "category").forEach { field ->
            val fieldSchema = properties.getAsJsonObject(field)
            assertEquals("string", fieldSchema.get("type").asString)
            assertTrue("Missing description for $field", fieldSchema.get("description").asString.isNotBlank())
        }
        listOf("keywords", "tools", "ingredients", "instructions").forEach { field ->
            val arraySchema = properties.getAsJsonObject(field)
            assertEquals("array", arraySchema.get("type").asString)
            assertEquals("string", arraySchema.getAsJsonObject("items").get("type").asString)
            assertTrue("Missing description for $field", arraySchema.get("description").asString.isNotBlank())
        }
        listOf("servings", "prepTimeMinutes", "cookTimeMinutes", "totalTimeMinutes").forEach { field ->
            val fieldSchema = properties.getAsJsonObject(field)
            val types =
                fieldSchema
                    .getAsJsonArray("anyOf")
                    .map { it.asJsonObject.get("type").asString }
            assertEquals(setOf("integer", "null"), types.toSet())
            assertTrue("Missing description for $field", fieldSchema.get("description").asString.isNotBlank())
        }
    }

    @Test
    fun `includes existing categories in remote responses prompt and schema description`() {
        val config =
            OpenAiCompatibleConfig(
                baseUrl = "https://api.openai.com",
                apiKey = "sk-test",
                modelId = "gpt-4o-mini",
            )
        val payload =
            OpenAiCompatibleVlmClient.buildResponsesRequestJson(
                config = config,
                imageBase64 = "QUJD",
                existingCategories = listOf("Backen", "Hauptgerichte"),
            )
        val root = JsonParser.parseString(payload).asJsonObject
        val userText =
            root
                .getAsJsonArray("input")
                .single()
                .asJsonObject
                .getAsJsonArray("content")
                .get(0)
                .asJsonObject
                .get("text")
                .asString
        val categoryDescription =
            root
                .getAsJsonObject("text")
                .getAsJsonObject("format")
                .getAsJsonObject("schema")
                .getAsJsonObject("properties")
                .getAsJsonObject("category")
                .get("description")
                .asString

        assertTrue(userText.contains("Backen, Hauptgerichte"))
        assertTrue(categoryDescription.contains("Backen, Hauptgerichte"))
    }

    @Test
    fun `serializes configured reasoning effort and retries without reasoning on HTTP 400`() =
        runTest {
            val capturedPayloads = mutableListOf<String>()
            var attempt = 0
            val fakeClient =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        val request = chain.request()
                        val buffer = Buffer()
                        request.body?.writeTo(buffer)
                        capturedPayloads += buffer.readUtf8()
                        attempt++
                        if (attempt == 1) {
                            Response
                                .Builder()
                                .request(request)
                                .protocol(Protocol.HTTP_1_1)
                                .code(400)
                                .message("Bad Request")
                                .body(
                                    """{"error":{"message":"Unsupported parameter: reasoning.effort is not supported by this model"}}"""
                                        .toResponseBody("application/json".toMediaType()),
                                ).build()
                        } else {
                            Response
                                .Builder()
                                .request(request)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(
                                    """{"object":"response","output_text":"{\"name\":\"Soup\"}"}"""
                                        .toResponseBody("application/json".toMediaType()),
                                ).build()
                        }
                    }.build()

            val client = OpenAiCompatibleVlmClient(fakeClient) { }
            val config =
                OpenAiCompatibleConfig(
                    baseUrl = "https://api.openai.com/v1",
                    apiKey = "sk-test",
                    modelId = "gpt-5",
                    thinkingEnabled = true,
                    thinkingEffort = VlmThinkingEffort.HIGH,
                )

            val result = client.extractRecipeJson(config, "QUJD")
            assertEquals("{\"name\":\"Soup\"}", result)
            assertEquals(2, capturedPayloads.size)

            val firstPayload = JsonParser.parseString(capturedPayloads[0]).asJsonObject
            assertEquals("high", firstPayload.getAsJsonObject("reasoning").get("effort").asString)

            val retryPayload = JsonParser.parseString(capturedPayloads[1]).asJsonObject
            assertFalse(retryPayload.has("reasoning"))
        }

    @Test
    fun `builds simpler text formats when an endpoint rejects structured output`() {
        val config =
            OpenAiCompatibleConfig(
                baseUrl = "https://api.openai.com",
                apiKey = "sk-test",
                modelId = "gpt-4o-mini",
            )

        val jsonObjectPayload =
            OpenAiCompatibleVlmClient.buildResponsesRequestJson(
                config = config,
                imageBase64 = "QUJD",
                responseFormat = ResponseFormat.JSON_OBJECT,
            )
        val jsonObjectRoot = JsonParser.parseString(jsonObjectPayload).asJsonObject
        assertEquals(
            "json_object",
            jsonObjectRoot
                .getAsJsonObject("text")
                .getAsJsonObject("format")
                .get("type")
                .asString,
        )

        val plainPayload =
            OpenAiCompatibleVlmClient.buildResponsesRequestJson(
                config = config,
                imageBase64 = "QUJD",
                responseFormat = ResponseFormat.NONE,
            )
        assertFalse(JsonParser.parseString(plainPayload).asJsonObject.has("text"))
    }

    @Test
    fun `treats empty assistant content as a model response instead of a protocol error`() {
        val reasoningOnlyResponse =
            """
            {
              "id": "resp_test",
              "object": "response",
              "status": "incomplete",
              "incomplete_details": {"reason": "max_output_tokens"},
              "output": [
                {"type": "reasoning", "id": "rs_1", "summary": []}
              ]
            }
            """.trimIndent()

        assertEquals(
            "",
            OpenAiCompatibleVlmClient.parseResponsesContent(
                reasoningOnlyResponse,
                allowEmptyContent = true,
            ),
        )

        val exception =
            assertThrows(OpenAiCompatibleApiException::class.java) {
                OpenAiCompatibleVlmClient.parseResponsesContent(reasoningOnlyResponse)
            }
        assertFalse(exception.isProtocolError)
        assertTrue(exception.isEmptyContent)
        assertEquals("max_output_tokens", exception.finishReason)
        assertTrue(exception.message.orEmpty().contains("no text"))
    }

    @Test
    fun `keeps non responses api payloads classified as protocol errors`() {
        val exception =
            assertThrows(OpenAiCompatibleApiException::class.java) {
                OpenAiCompatibleVlmClient.parseResponsesContent("""{"unexpected":"payload"}""")
            }
        assertTrue(exception.isProtocolError)
        assertFalse(exception.isEmptyContent)
    }

    @Test
    fun `text probe has enough token budget for reasoning models`() {
        assertTrue(OpenAiCompatibleVlmClient.TEXT_TEST_MAX_TOKENS >= 128)
    }

    @Test
    fun `extracts upstream provider details from openrouter error metadata`() {
        val nvidia503Body =
            """
            {
              "error": {
                "message": "Provider returned error",
                "code": 503,
                "metadata": {
                  "raw": "{\"error\":{\"message\":\"content safety screening is temporarily unavailable\"}}",
                  "provider_name": "Nvidia"
                }
              }
            }
            """.trimIndent()
        assertEquals(
            "Provider returned error (Nvidia: content safety screening is temporarily unavailable)",
            OpenAiCompatibleVlmClient.extractErrorMessage(nvidia503Body),
        )

        val google429Body =
            """
            {
              "error": {
                "message": "Provider returned error",
                "code": 429,
                "metadata": {
                  "raw": "google/gemma-4-26b-a4b-it:free is temporarily rate-limited upstream.",
                  "provider_name": "Google AI Studio"
                }
              }
            }
            """.trimIndent()
        assertEquals(
            "Provider returned error (Google AI Studio: google/gemma-4-26b-a4b-it:free is temporarily rate-limited upstream.)",
            OpenAiCompatibleVlmClient.extractErrorMessage(google429Body),
        )

        val plainOpenAiError = """{"error":{"message":"Incorrect API key provided"}}"""
        assertEquals(
            "Incorrect API key provided",
            OpenAiCompatibleVlmClient.extractErrorMessage(plainOpenAiError),
        )
    }

    @Test
    fun `retries transient 503 responses without downgrading structured output`() =
        runTest {
            val capturedPayloads = mutableListOf<String>()
            val recordedDelays = mutableListOf<Long>()
            var attempt = 0
            val fakeClient =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        val request = chain.request()
                        val buffer = Buffer()
                        request.body?.writeTo(buffer)
                        capturedPayloads += buffer.readUtf8()
                        attempt++
                        if (attempt <= 2) {
                            Response
                                .Builder()
                                .request(request)
                                .protocol(Protocol.HTTP_1_1)
                                .code(503)
                                .message("Service Unavailable")
                                .apply {
                                    if (attempt == 1) {
                                        header("Retry-After", "3")
                                    }
                                }.body(
                                    """{"error":{"message":"Provider returned error","code":503,"metadata":{"provider_name":"Nvidia","raw":"{\"error\":{\"message\":\"content safety screening is temporarily unavailable\"}}"}}}"""
                                        .toResponseBody("application/json".toMediaType()),
                                ).build()
                        } else {
                            Response
                                .Builder()
                                .request(request)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(
                                    """{"object":"response","output_text":"{\"name\":\"Pancakes\"}"}"""
                                        .toResponseBody("application/json".toMediaType()),
                                ).build()
                        }
                    }.build()

            val client = OpenAiCompatibleVlmClient(fakeClient) { recordedDelays += it }
            val config =
                OpenAiCompatibleConfig(
                    baseUrl = "https://openrouter.ai/api/v1",
                    apiKey = "sk-test",
                    modelId = "openrouter/free",
                )

            val result = client.extractRecipeJson(config, "QUJD")

            assertEquals("{\"name\":\"Pancakes\"}", result)
            assertEquals(3, capturedPayloads.size)
            assertEquals(listOf(3_000L, 2_000L), recordedDelays)
            capturedPayloads.forEach { payload ->
                val root = JsonParser.parseString(payload).asJsonObject
                assertTrue(root.has("temperature"))
                assertEquals(
                    "json_schema",
                    root
                        .getAsJsonObject("text")
                        .getAsJsonObject("format")
                        .get("type")
                        .asString,
                )
            }
        }

    @Test
    fun `surfaces enriched provider error after exhausting 503 retries`() =
        runTest {
            var attempts = 0
            val fakeClient =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        attempts++
                        Response
                            .Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(503)
                            .message("Service Unavailable")
                            .body(
                                """{"error":{"message":"Provider returned error","code":503,"metadata":{"provider_name":"Nvidia","raw":"{\"error\":{\"message\":\"content safety screening is temporarily unavailable\"}}"}}}"""
                                    .toResponseBody("application/json".toMediaType()),
                            ).build()
                    }.build()

            val client = OpenAiCompatibleVlmClient(fakeClient) { }
            val config =
                OpenAiCompatibleConfig(
                    baseUrl = "https://openrouter.ai/api/v1",
                    apiKey = "sk-test",
                    modelId = "openrouter/free",
                )

            val result = client.testVisionRecipeExtraction(config, "QUJD")
            val exception = result.exceptionOrNull() as OpenAiCompatibleApiException

            assertEquals(3, attempts)
            assertEquals(503, exception.httpCode)
            assertEquals(
                "HTTP 503: Provider returned error (Nvidia: content safety screening is temporarily unavailable)",
                exception.message,
            )
        }

    @Test
    fun `maps 503 failures to server unavailable remediation in diagnostics`() {
        val diagnostics =
            OpenAiConfigurationDiagnostics(
                client = mock<OpenAiCompatibleVlmClient>(),
                imagePreprocessor = mock<VlmImagePreprocessor>(),
                parser = ScannedRecipeParser(),
            )
        val error =
            OpenAiCompatibleApiException(
                message = "HTTP 503: Provider returned error (Nvidia: content safety screening is temporarily unavailable)",
                httpCode = 503,
            )

        val chatRemediation = diagnostics.chatFailureRemediation(error) as UiText.StringResource
        val visionRemediation = diagnostics.visionFailureRemediation(error) as UiText.StringResource
        assertEquals(R.string.vlm_test_openai_fix_server_unavailable, chatRemediation.resId)
        assertEquals(R.string.vlm_test_openai_fix_server_unavailable, visionRemediation.resId)
    }
}
