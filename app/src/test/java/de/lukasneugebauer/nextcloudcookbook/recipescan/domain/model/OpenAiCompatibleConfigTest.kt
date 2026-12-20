package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import com.google.gson.JsonParser
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiCompatibleApiException
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiCompatibleVlmClient
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.ResponseFormat
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeResponseSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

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
        }
        listOf("keywords", "tools", "ingredients", "instructions").forEach { field ->
            val arraySchema = properties.getAsJsonObject(field)
            assertEquals("array", arraySchema.get("type").asString)
            assertEquals("string", arraySchema.getAsJsonObject("items").get("type").asString)
        }
        listOf("servings", "prepTimeMinutes", "cookTimeMinutes", "totalTimeMinutes").forEach { field ->
            val types =
                properties
                    .getAsJsonObject(field)
                    .getAsJsonArray("anyOf")
                    .map { it.asJsonObject.get("type").asString }
            assertEquals(setOf("integer", "null"), types.toSet())
        }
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
}
