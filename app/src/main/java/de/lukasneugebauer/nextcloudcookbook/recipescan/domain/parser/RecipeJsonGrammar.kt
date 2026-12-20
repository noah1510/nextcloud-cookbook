package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

/**
 * Prompt instructions, field descriptions, and llama.cpp GBNF grammar for constrained
 * recipe JSON extraction.
 */
object RecipeJsonGrammar {
    private const val MAX_EXISTING_CATEGORIES = 30

    const val SYSTEM_PROMPT =
        "You extract cooking recipes from photos of cookbooks, magazines, or handwritten notes. " +
            "Transcribe the recipe faithfully in the exact language shown in the image. " +
            "Do not invent ingredients, steps, times, or descriptions that are not shown. " +
            "Use \"\" for missing text fields, null for missing numbers, and [] for missing lists. " +
            "Respond ONLY with a single valid JSON object matching the requested schema."

    val FIELD_ORDER: List<String> =
        listOf(
            "name",
            "servings",
            "ingredients",
            "instructions",
            "description",
            "prepTimeMinutes",
            "cookTimeMinutes",
            "totalTimeMinutes",
            "tools",
            "category",
            "keywords",
        )

    private val BASE_FIELD_DESCRIPTIONS: Map<String, String> =
        linkedMapOf(
            "name" to "Short dish title as shown in the image.",
            "servings" to
                "Integer number of servings, portions, or pieces explicitly stated in the image (e.g. 4); null if not stated.",
            "ingredients" to
                "Ingredients with their quantities and units as shown, one per entry (e.g. \"250 g Mehl\").",
            "instructions" to
                "Preparation and cooking steps in order, one clear step per entry, transcribed from the image.",
            "description" to
                "Optional 1-2 sentence intro or summary printed separately about the dish; \"\" if none is printed. " +
                "Never copy or repeat preparation instructions here.",
            "prepTimeMinutes" to
                "Active preparation time in minutes before cooking or baking, only if explicitly stated; otherwise null. " +
                "Do not split a cooking or baking time range (e.g. \"8-10 min\") into prepTimeMinutes and cookTimeMinutes.",
            "cookTimeMinutes" to
                "Cooking, baking, or simmering time in minutes, only if explicitly stated " +
                "(for a range like \"8-10 min\", use the upper bound as a single integer, e.g. 10); otherwise null.",
            "totalTimeMinutes" to
                "Total time in minutes only if explicitly stated, or prepTimeMinutes + cookTimeMinutes when both are " +
                "explicitly known; otherwise null.",
            "tools" to
                "Physical kitchen cookware, utensils, or appliances explicitly mentioned in the recipe " +
                "(e.g. pan, oven, mixing bowl, baking sheet). Never include ingredients, dough, or food items. " +
                "Use [] if no kitchen tools are mentioned.",
            "category" to
                "Single broad dish category in the recipe's language matching what the dish actually is " +
                "(e.g. baking, dessert, main dish, soup, salad, drink), or \"\" if unclear.",
            "keywords" to
                "0 to 5 short high-level recipe tags in the recipe's language describing dish type, occasion, cuisine, " +
                "or diet (e.g. cookies, Christmas, baking, vegetarian). Never list individual ingredients here. " +
                "Use [] if none clearly apply.",
        )

    private val FIELD_TYPES: Map<String, String> =
        mapOf(
            "name" to "string",
            "servings" to "integer or null",
            "ingredients" to "array of strings",
            "instructions" to "array of strings",
            "description" to "string",
            "prepTimeMinutes" to "integer or null",
            "cookTimeMinutes" to "integer or null",
            "totalTimeMinutes" to "integer or null",
            "tools" to "array of strings",
            "category" to "string",
            "keywords" to "array of strings",
        )

    fun sanitizeExistingCategories(existingCategories: List<String>): List<String> =
        existingCategories
            .map { it.replace(WHITESPACE_REGEX, " ").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_EXISTING_CATEGORIES)

    fun fieldDescription(
        fieldName: String,
        existingCategories: List<String> = emptyList(),
    ): String {
        if (fieldName == "category") {
            val sanitized = sanitizeExistingCategories(existingCategories)
            if (sanitized.isNotEmpty()) {
                return "Single broad dish category in the recipe's language matching what the dish actually is. " +
                    "Prefer an exact match from these existing cookbook categories if one clearly fits: " +
                    "${sanitized.joinToString(", ")}; otherwise use another fitting short category or \"\"."
            }
        }
        return requireNotNull(BASE_FIELD_DESCRIPTIONS[fieldName]) { "Unknown recipe field: $fieldName" }
    }

    fun buildUserPrompt(existingCategories: List<String> = emptyList()): String =
        buildString {
            append("Extract the recipe from this image as a single JSON object with these fields in order:\n")
            FIELD_ORDER.forEach { field ->
                val type = requireNotNull(FIELD_TYPES[field]) { "Unknown recipe field type: $field" }
                val description = fieldDescription(field, existingCategories)
                append("- ")
                append(field)
                append(" (")
                append(type)
                append("): ")
                append(description)
                append('\n')
            }
        }.trimEnd()

    val USER_PROMPT: String = buildUserPrompt()

    /**
     * llama.cpp GBNF grammar constraining generation to the exact recipe extraction JSON schema.
     * Verbatim recipe content (name, servings, ingredients, instructions) is generated first so
     * compact 2B Vision-Language Models with thinking disabled can ground derived metadata
     * (description, times, tools, category, keywords) in the already-transcribed text.
     */
    val GBNF: String =
        """
        root ::= ws "{" ws
            "\"name\"" ws ":" ws string ws "," ws
            "\"servings\"" ws ":" ws nullable-int ws "," ws
            "\"ingredients\"" ws ":" ws string-array ws "," ws
            "\"instructions\"" ws ":" ws string-array ws "," ws
            "\"description\"" ws ":" ws string ws "," ws
            "\"prepTimeMinutes\"" ws ":" ws nullable-int ws "," ws
            "\"cookTimeMinutes\"" ws ":" ws nullable-int ws "," ws
            "\"totalTimeMinutes\"" ws ":" ws nullable-int ws "," ws
            "\"tools\"" ws ":" ws string-array ws "," ws
            "\"category\"" ws ":" ws string ws "," ws
            "\"keywords\"" ws ":" ws string-array ws
            "}" ws

        nullable-int ::= "null" | [0-9] [0-9]? [0-9]? [0-9]?

        string-array ::= "[" ws (string (ws "," ws string)*)? ws "]"

        string ::= "\"" (
            [^"\\\x7F\x00-\x1F] |
            "\\" (["\\/bfnrt] | "u" [0-9a-fA-F] [0-9a-fA-F] [0-9a-fA-F] [0-9a-fA-F])
        )* "\""

        ws ::= [ \t\n\r]*
        """.trimIndent()

    private val WHITESPACE_REGEX = Regex("\\s+")
}
