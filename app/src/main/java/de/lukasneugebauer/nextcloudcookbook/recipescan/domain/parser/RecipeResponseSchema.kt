package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * JSON Schema for the exact recipe object the scanner expects from an OpenAI-compatible
 * Responses API endpoint. Sent as a strict `text.format` schema so remote models are
 * constrained to the same shape that the local GBNF grammar enforces.
 */
object RecipeResponseSchema {
    const val NAME = "recipe"

    private val REQUIRED_FIELDS =
        listOf(
            "name",
            "description",
            "servings",
            "prepTimeMinutes",
            "cookTimeMinutes",
            "totalTimeMinutes",
            "category",
            "keywords",
            "tools",
            "ingredients",
            "instructions",
        )

    val schema: JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            addProperty("additionalProperties", false)

            val properties = JsonObject()
            properties.addStringField("name")
            properties.addStringField("description")
            properties.addNullableIntField("servings")
            properties.addNullableIntField("prepTimeMinutes")
            properties.addNullableIntField("cookTimeMinutes")
            properties.addNullableIntField("totalTimeMinutes")
            properties.addStringField("category")
            properties.addStringArrayField("keywords")
            properties.addStringArrayField("tools")
            properties.addStringArrayField("ingredients")
            properties.addStringArrayField("instructions")
            add("properties", properties)

            val required = JsonArray()
            REQUIRED_FIELDS.forEach { required.add(it) }
            add("required", required)
        }

    private fun JsonObject.addStringField(name: String) {
        add(name, JsonObject().apply { addProperty("type", "string") })
    }

    private fun JsonObject.addStringArrayField(name: String) {
        add(
            name,
            JsonObject().apply {
                addProperty("type", "array")
                add("items", JsonObject().apply { addProperty("type", "string") })
            },
        )
    }

    private fun JsonObject.addNullableIntField(name: String) {
        val variants = JsonArray()
        variants.add(JsonObject().apply { addProperty("type", "integer") })
        variants.add(JsonObject().apply { addProperty("type", "null") })
        add(
            name,
            JsonObject().apply { add("anyOf", variants) },
        )
    }
}
