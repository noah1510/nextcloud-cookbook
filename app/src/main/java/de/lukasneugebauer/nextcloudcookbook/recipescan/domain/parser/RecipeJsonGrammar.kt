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
            "Every text field (name, ingredients, instructions, description, tools, keywords, category) " +
            "MUST be written in the exact language of the recipe in the image — never translate into English or another language. " +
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
            "keywords",
            "category",
        )

    private val BASE_FIELD_DESCRIPTIONS: Map<String, String> =
        linkedMapOf(
            "name" to "Short dish title exactly as shown in the image.",
            "servings" to
                "Integer number of servings, portions, or pieces explicitly stated in the image (e.g. 4); null if not stated.",
            "ingredients" to
                "List of individual ingredients in the recipe's language, strictly ONE single ingredient per entry. " +
                "Write each entry as \"<quantity> <unit> <name>\", e.g. \"300 g Mehl\" or \"1 Pck. Backpulver\": " +
                "put the quantity before the name, never in parentheses after it. Always use one entry per " +
                "ingredient, even when the source groups several on one line, in two columns (quantity beside " +
                "name), or with \"&\", \"und\" or \"/\"; pair each quantity with its matching name. Commas and " +
                "semicolons are only examples of separators, not the only ones. Never merge two ingredients or " +
                "two quantities into one entry. If ingredients are grouped under a sub-heading (e.g. a label " +
                "with a colon), put the sub-heading as its own entry prefixed with \"## \" (without the colon), " +
                "followed by each ingredient as a separate entry.",
            "instructions" to
                "Preparation and cooking steps in order, transcribed faithfully in the recipe's language. " +
                "Split a printed text block at sentence boundaries into one entry per complete action; never " +
                "merge several sentences into one entry and never include printed step labels such as " +
                "\"Schritt 1:\". Do not split a single sentence into fragments.",
            "description" to
                "Optional 1-2 sentence intro or summary printed separately about the dish, in the recipe's " +
                "language; \"\" if none is printed. Never copy or repeat preparation instructions here.",
            "prepTimeMinutes" to
                "Active preparation time in minutes before cooking or baking, only if explicitly stated; " +
                "otherwise null. Do not split a cooking or baking time range (e.g. \"8-10 min\") into " +
                "prepTimeMinutes and cookTimeMinutes.",
            "cookTimeMinutes" to
                "Cooking, baking, or simmering time in minutes, only if explicitly stated " +
                "(for a range like \"8-10 min\", use the upper bound as a single integer, e.g. 10); otherwise null.",
            "totalTimeMinutes" to
                "Total time in minutes only if explicitly stated, or prepTimeMinutes + cookTimeMinutes when " +
                "both are explicitly known; otherwise null.",
            "tools" to
                "Physical kitchen cookware, utensils, or appliances explicitly mentioned in the recipe, " +
                "written strictly in the recipe's language. Never include ingredients, dough, or food items. " +
                "Use [] if no kitchen tools are mentioned.",
            "keywords" to
                "0 to 5 short general recipe tags written strictly in the exact language of the recipe " +
                "(never in English unless the recipe itself is in English), describing the kind of dish or " +
                "preparation method. Do not list individual ingredients here. Use [] if none clearly apply.",
            "category" to
                "One short broad dish category written strictly in the exact language of the recipe for the " +
                "finished dish itself, or \"\" if unclear.",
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
            "keywords" to "array of strings",
            "category" to "string",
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
                return "One short broad dish category written strictly in the exact language of the recipe " +
                    "for the finished dish itself, or \"\" if unclear. Existing cookbook categories for " +
                    "reference: ${sanitized.joinToString(", ")} — only reuse one if it genuinely matches " +
                    "the finished dish."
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

    private val ROOT_RULE: String =
        listOf(
            """ws "{" ws""",
            """"\"name\"" ws ":" ws string ws "," ws""",
            """"\"servings\"" ws ":" ws nullable-int ws "," ws""",
            """"\"ingredients\"" ws ":" ws string-array ws "," ws""",
            """"\"instructions\"" ws ":" ws string-array ws "," ws""",
            """"\"description\"" ws ":" ws string ws "," ws""",
            """"\"prepTimeMinutes\"" ws ":" ws nullable-int ws "," ws""",
            """"\"cookTimeMinutes\"" ws ":" ws nullable-int ws "," ws""",
            """"\"totalTimeMinutes\"" ws ":" ws nullable-int ws "," ws""",
            """"\"tools\"" ws ":" ws string-array ws "," ws""",
            """"\"keywords\"" ws ":" ws string-array ws "," ws""",
            """"\"category\"" ws ":" ws string ws""",
            """ "}" """.trim(),
        ).joinToString(separator = " ", prefix = "root ::= ")

    /**
     * llama.cpp GBNF grammar constraining generation to the exact recipe extraction JSON schema.
     * Each rule stays on a single line because llama.cpp's GBNF parser terminates top-level rules
     * at newlines outside parentheses. Whitespace is bounded to prevent small models from looping
     * on newlines/spaces. Verbatim recipe content (name, servings, ingredients, instructions) is
     * generated first so compact VLMs can ground derived metadata (description, times, tools,
     * keywords, category) in the already-transcribed text, with keywords directly preceding
     * category to reinforce dish classification.
     */
    val GBNF: String =
        listOf(
            ROOT_RULE,
            """nullable-int ::= "null" | [0-9] [0-9]? [0-9]? [0-9]?""",
            """string-array ::= "[" ws (string (ws "," ws string)*)? ws "]" """,
            """string ::= "\"" ([^"\\\x7F\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F] [0-9a-fA-F] [0-9a-fA-F] [0-9a-fA-F]))* "\"" """,
            """ws ::= [ \t\n\r]? [ \t\n\r]? [ \t\n\r]? [ \t\n\r]? [ \t\n\r]? [ \t\n\r]?""",
        ).joinToString(separator = "\n") { it.trimEnd() }

    private val WHITESPACE_REGEX = Regex("\\s+")
}
