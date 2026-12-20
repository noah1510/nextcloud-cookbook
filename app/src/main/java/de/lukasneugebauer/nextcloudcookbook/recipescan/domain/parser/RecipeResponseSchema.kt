package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * JSON Schema for the exact recipe object the scanner expects from an OpenAI-compatible
 * Responses API endpoint. Sent as a strict `text.format` schema so remote models are
 * constrained to the same shape and field semantics that the local GBNF grammar and prompt
 * enforce.
 */
object RecipeResponseSchema {
    const val NAME = "recipe"

    val schema: JsonObject = buildSchema()

    fun buildSchema(existingCategories: List<String> = emptyList()): JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            addProperty("additionalProperties", false)

            val properties = JsonObject()
            properties.addStringField("name", RecipeJsonGrammar.fieldDescription("name", existingCategories))
            properties.addNullableIntField("servings", RecipeJsonGrammar.fieldDescription("servings", existingCategories))
            properties.addStringArrayField("ingredients", RecipeJsonGrammar.fieldDescription("ingredients", existingCategories))
            properties.addStringArrayField("instructions", RecipeJsonGrammar.fieldDescription("instructions", existingCategories))
            properties.addStringField("description", RecipeJsonGrammar.fieldDescription("description", existingCategories))
            properties.addNullableIntField(
                "prepTimeMinutes",
                RecipeJsonGrammar.fieldDescription("prepTimeMinutes", existingCategories),
            )
            properties.addNullableIntField(
                "cookTimeMinutes",
                RecipeJsonGrammar.fieldDescription("cookTimeMinutes", existingCategories),
            )
            properties.addNullableIntField(
                "totalTimeMinutes",
                RecipeJsonGrammar.fieldDescription("totalTimeMinutes", existingCategories),
            )
            properties.addStringArrayField("tools", RecipeJsonGrammar.fieldDescription("tools", existingCategories))
            properties.addStringField("category", RecipeJsonGrammar.fieldDescription("category", existingCategories))
            properties.addStringArrayField("keywords", RecipeJsonGrammar.fieldDescription("keywords", existingCategories))
            add("properties", properties)

            val required = JsonArray()
            RecipeJsonGrammar.FIELD_ORDER.forEach { required.add(it) }
            add("required", required)
        }

    private fun JsonObject.addStringField(
        name: String,
        description: String,
    ) {
        add(
            name,
            JsonObject().apply {
                addProperty("type", "string")
                addProperty("description", description)
            },
        )
    }

    private fun JsonObject.addStringArrayField(
        name: String,
        description: String,
    ) {
        add(
            name,
            JsonObject().apply {
                addProperty("type", "array")
                add("items", JsonObject().apply { addProperty("type", "string") })
                addProperty("description", description)
            },
        )
    }

    private fun JsonObject.addNullableIntField(
        name: String,
        description: String,
    ) {
        val variants = JsonArray()
        variants.add(JsonObject().apply { addProperty("type", "integer") })
        variants.add(JsonObject().apply { addProperty("type", "null") })
        add(
            name,
            JsonObject().apply {
                add("anyOf", variants)
                addProperty("description", description)
            },
        )
    }
}
