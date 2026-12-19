package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

/**
 * Prompt instructions and llama.cpp GBNF grammar for constrained recipe JSON extraction.
 */
object RecipeJsonGrammar {
    const val SYSTEM_PROMPT =
        "You extract cooking recipes from photos of cookbooks, magazines, or handwritten notes. " +
            "Transcribe the recipe in the exact language shown in the image. " +
            "Do not invent ingredients or steps that are not visible. " +
            "Use null for unknown numbers and empty arrays [] for missing lists. " +
            "Respond ONLY with a single valid JSON object matching the requested schema."

    const val USER_PROMPT =
        "Extract the recipe from this image as JSON with fields: " +
            "name (string), description (string), servings (integer or null), " +
            "prepTimeMinutes (integer or null), cookTimeMinutes (integer or null), " +
            "totalTimeMinutes (integer or null), category (string), " +
            "keywords (array of strings), tools (array of strings), " +
            "ingredients (array of strings, one ingredient with quantity per entry), " +
            "instructions (array of strings, one clear step per entry)."

    /**
     * llama.cpp GBNF grammar constraining generation to the exact recipe extraction JSON schema.
     * Enforcing a fixed key order keeps decoding deterministic and prevents schema drift on
     * compact 1.6B-2B Vision-Language Models.
     */
    val GBNF: String =
        """
        root ::= ws "{" ws
            "\"name\"" ws ":" ws string ws "," ws
            "\"description\"" ws ":" ws string ws "," ws
            "\"servings\"" ws ":" ws nullable-int ws "," ws
            "\"prepTimeMinutes\"" ws ":" ws nullable-int ws "," ws
            "\"cookTimeMinutes\"" ws ":" ws nullable-int ws "," ws
            "\"totalTimeMinutes\"" ws ":" ws nullable-int ws "," ws
            "\"category\"" ws ":" ws string ws "," ws
            "\"keywords\"" ws ":" ws string-array ws "," ws
            "\"tools\"" ws ":" ws string-array ws "," ws
            "\"ingredients\"" ws ":" ws string-array ws "," ws
            "\"instructions\"" ws ":" ws string-array ws
            "}" ws

        nullable-int ::= "null" | [0-9] [0-9]? [0-9]? [0-9]?

        string-array ::= "[" ws (string (ws "," ws string)*)? ws "]"

        string ::= "\"" (
            [^"\\\x7F\x00-\x1F] |
            "\\" (["\\/bfnrt] | "u" [0-9a-fA-F] [0-9a-fA-F] [0-9a-fA-F] [0-9a-fA-F])
        )* "\""

        ws ::= [ \t\n\r]*
        """.trimIndent()
}
