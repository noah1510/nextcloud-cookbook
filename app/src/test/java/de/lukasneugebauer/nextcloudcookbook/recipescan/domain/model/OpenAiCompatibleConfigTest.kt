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
        assertEquals("https://api.openai.com/v1/chat/completions", config.chatCompletionsEndpoint)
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
    fun `parses chat completion content as string or content parts`() {
        val stringContent =
            """
            {
              "choices": [
                {"message": {"role": "assistant", "content": "{\"name\":\"Soup\"}"}}
              ]
            }
            """.trimIndent()
        assertEquals(
            "{\"name\":\"Soup\"}",
            OpenAiCompatibleVlmClient.parseChatCompletionContent(stringContent),
        )

        val partsContent =
            """
            {
              "choices": [
                {
                  "message": {
                    "role": "assistant",
                    "content": [
                      {"type": "text", "text": "{\"name\":"},
                      {"type": "text", "text": "\"Soup\"}"}
                    ]
                  }
                }
              ]
            }
            """.trimIndent()
        assertEquals(
            "{\"name\":\"Soup\"}",
            OpenAiCompatibleVlmClient.parseChatCompletionContent(partsContent),
        )
    }

    @Test
    fun `surfaces api error messages from failed responses`() {
        val exception =
            assertThrows(OpenAiCompatibleApiException::class.java) {
                OpenAiCompatibleVlmClient.parseChatCompletionContent(
                    """{"error":{"message":"Incorrect API key provided"}}""",
                )
            }
        assertEquals("Incorrect API key provided", exception.message)
    }

    @Test
    fun `builds a text-only chat payload for API key validation`() {
        val config =
            OpenAiCompatibleConfig(
                baseUrl = "https://api.openai.com",
                apiKey = "sk-test",
                modelId = "gpt-4o-mini",
            )
        val payload =
            OpenAiCompatibleVlmClient.buildTextChatRequestJson(
                config = config,
                maxTokens = 16,
                includeTemperature = false,
            )
        val root = JsonParser.parseString(payload).asJsonObject

        assertEquals("gpt-4o-mini", root.get("model").asString)
        assertEquals(16, root.get("max_tokens").asInt)
        assertFalse(root.has("temperature"))
        assertFalse(root.get("stream").asBoolean)
        val message = root.getAsJsonArray("messages").single().asJsonObject
        assertEquals("user", message.get("role").asString)
        assertEquals(OpenAiCompatibleVlmClient.TEXT_TEST_PROMPT, message.get("content").asString)
    }

    @Test
    fun `builds a vision chat payload with strict structured output and no token limit`() {
        val config =
            OpenAiCompatibleConfig(
                baseUrl = "https://api.openai.com",
                apiKey = "sk-test",
                modelId = "  gpt-4o-mini  ",
            )
        val payload =
            OpenAiCompatibleVlmClient.buildChatRequestJson(
                config = config,
                imageBase64 = "QUJD",
                includeTemperature = false,
            )
        val root = JsonParser.parseString(payload).asJsonObject

        assertEquals("gpt-4o-mini", root.get("model").asString)
        assertFalse(root.has("temperature"))
        assertFalse(root.has("max_tokens"))
        assertFalse(root.has("max_completion_tokens"))
        assertFalse(root.get("stream").asBoolean)

        val responseFormat = root.getAsJsonObject("response_format")
        assertEquals("json_schema", responseFormat.get("type").asString)
        val jsonSchema = responseFormat.getAsJsonObject("json_schema")
        assertEquals("recipe", jsonSchema.get("name").asString)
        assertTrue(jsonSchema.get("strict").asBoolean)

        val messages = root.getAsJsonArray("messages")
        val systemMessage = messages.get(0).asJsonObject
        assertEquals("system", systemMessage.get("role").asString)

        val userMessage = messages.get(1).asJsonObject
        val userContent = userMessage.getAsJsonArray("content")
        val textPart = userContent.get(0).asJsonObject
        assertEquals("text", textPart.get("type").asString)

        val imagePart = userContent.get(1).asJsonObject
        assertEquals("image_url", imagePart.get("type").asString)
        assertEquals(
            "data:image/jpeg;base64,QUJD",
            imagePart
                .getAsJsonObject("image_url")
                .get("url")
                .asString,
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
    fun `builds simpler response formats when an endpoint rejects structured output`() {
        val config =
            OpenAiCompatibleConfig(
                baseUrl = "https://api.openai.com",
                apiKey = "sk-test",
                modelId = "gpt-4o-mini",
            )

        val jsonObjectPayload =
            OpenAiCompatibleVlmClient.buildChatRequestJson(
                config = config,
                imageBase64 = "QUJD",
                responseFormat = ResponseFormat.JSON_OBJECT,
            )
        val jsonObjectRoot = JsonParser.parseString(jsonObjectPayload).asJsonObject
        assertEquals(
            "json_object",
            jsonObjectRoot.getAsJsonObject("response_format").get("type").asString,
        )

        val plainPayload =
            OpenAiCompatibleVlmClient.buildChatRequestJson(
                config = config,
                imageBase64 = "QUJD",
                responseFormat = ResponseFormat.NONE,
            )
        assertFalse(JsonParser.parseString(plainPayload).asJsonObject.has("response_format"))
    }

    @Test
    fun `treats empty assistant content as a model response instead of a protocol error`() {
        val reasoningOnlyResponse =
            """
            {
              "id": "chatcmpl-test",
              "object": "chat.completion",
              "choices": [
                {
                  "index": 0,
                  "message": {"role": "assistant", "content": null, "reasoning": "thinking"},
                  "finish_reason": "length"
                }
              ]
            }
            """.trimIndent()

        assertEquals(
            "",
            OpenAiCompatibleVlmClient.parseChatCompletionContent(
                reasoningOnlyResponse,
                allowEmptyContent = true,
            ),
        )

        val exception =
            assertThrows(OpenAiCompatibleApiException::class.java) {
                OpenAiCompatibleVlmClient.parseChatCompletionContent(reasoningOnlyResponse)
            }
        assertFalse(exception.isProtocolError)
        assertTrue(exception.isEmptyContent)
        assertEquals("length", exception.finishReason)
        assertTrue(exception.message.orEmpty().contains("no text"))
    }

    @Test
    fun `keeps non chat completion responses classified as protocol errors`() {
        val exception =
            assertThrows(OpenAiCompatibleApiException::class.java) {
                OpenAiCompatibleVlmClient.parseChatCompletionContent("""{"unexpected":"payload"}""")
            }
        assertTrue(exception.isProtocolError)
        assertFalse(exception.isEmptyContent)
    }

    @Test
    fun `text probe has enough token budget for reasoning models`() {
        assertTrue(OpenAiCompatibleVlmClient.TEXT_TEST_MAX_TOKENS >= 128)
    }
}
