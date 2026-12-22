package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

import com.google.gson.JsonElement
import com.google.gson.JsonParser

data class RecipeResponseValidation(
    val isValid: Boolean,
    val schemaValid: Boolean = false,
    val errors: List<String> = emptyList(),
)

/**
 * Verifies that an endpoint returned JSON matching the exact recipe schema requested by
 * [RecipeJsonGrammar.USER_PROMPT] / its GBNF schema (key names, JSON types, and non-empty
 * extracted recipe fields).
 */
object RecipeResponseValidator {
    private val requiredStringFields = listOf("name", "description", "category")

    private val requiredNullableIntFields =
        listOf(
            "servings",
            "prepTimeMinutes",
            "cookTimeMinutes",
            "totalTimeMinutes",
        )

    private val requiredStringArrayFields =
        listOf(
            "keywords",
            "tools",
            "ingredients",
            "instructions",
        )

    fun validate(
        rawOutput: String,
        parser: ScannedRecipeParser = ScannedRecipeParser(),
    ): RecipeResponseValidation {
        val jsonText =
            parser.extractJsonObject(rawOutput)
                ?: return RecipeResponseValidation(
                    isValid = false,
                    errors = listOf("Response did not contain a JSON object."),
                )

        val element =
            runCatching { JsonParser.parseString(jsonText) }
                .getOrElse { error ->
                    return RecipeResponseValidation(
                        isValid = false,
                        errors = listOf("Response contained malformed JSON: ${error.message}"),
                    )
                }

        if (!element.isJsonObject) {
            return RecipeResponseValidation(
                isValid = false,
                errors = listOf("Response JSON was not an object."),
            )
        }

        val root = element.asJsonObject
        val missing = mutableListOf<String>()
        val invalid = mutableListOf<String>()

        requiredStringFields.forEach { key ->
            if (!root.has(key)) {
                missing += key
            } else if (!isString(root.get(key))) {
                invalid += key
            }
        }

        requiredNullableIntFields.forEach { key ->
            if (!root.has(key)) {
                missing += key
            } else if (!isNullableNumber(root.get(key))) {
                invalid += key
            }
        }

        requiredStringArrayFields.forEach { key ->
            if (!root.has(key)) {
                missing += key
            } else if (!isStringArray(root.get(key))) {
                invalid += key
            }
        }

        val errors = mutableListOf<String>()
        if (missing.isNotEmpty()) {
            errors += "missing fields: ${missing.joinToString(", ")}"
        }
        if (invalid.isNotEmpty()) {
            errors += "invalid fields: ${invalid.joinToString(", ")}"
        }
        if (errors.isNotEmpty()) {
            return RecipeResponseValidation(isValid = false, errors = errors)
        }

        val draft =
            parser.parse(rawOutput).getOrElse { error ->
                return RecipeResponseValidation(
                    isValid = false,
                    schemaValid = true,
                    errors = listOf(error.message ?: "Recipe content could not be parsed."),
                )
            }

        if (draft.name.isBlank() || draft.ingredients.isEmpty() || draft.instructions.isEmpty()) {
            return RecipeResponseValidation(
                isValid = false,
                schemaValid = true,
                errors = listOf("Recipe fields were present but empty (name, ingredients, or instructions missing)."),
            )
        }

        return RecipeResponseValidation(isValid = true, schemaValid = true)
    }

    private fun isString(element: JsonElement?): Boolean = element != null && element.isJsonPrimitive && element.asJsonPrimitive.isString

    private fun isNullableNumber(element: JsonElement?): Boolean {
        if (element == null) return false
        if (element.isJsonNull) return true
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return false
        return runCatching { element.asBigDecimal.stripTrailingZeros().scale() <= 0 }.getOrDefault(false)
    }

    private fun isStringArray(element: JsonElement?): Boolean {
        if (element == null || !element.isJsonArray) return false
        return element.asJsonArray.all { item ->
            item != null && item.isJsonPrimitive && item.asJsonPrimitive.isString
        }
    }
}
