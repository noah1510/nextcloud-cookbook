package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannedRecipeParserUnitTest {
    private val parser = ScannedRecipeParser()

    @Test
    fun `parses valid schema-constrained German recipe JSON`() {
        val raw =
            """
            {
              "name": "Klassische Pfannkuchen",
              "description": "Schnelle dünne Eierkuchen für die ganze Familie",
              "servings": 4,
              "prepTimeMinutes": 10,
              "cookTimeMinutes": 20,
              "totalTimeMinutes": 30,
              "category": "Hauptgericht",
              "keywords": ["Vegetarisch", "Schnell"],
              "tools": ["Pfanne", "Schneebesen"],
              "ingredients": ["250 g Mehl", "400 ml Milch", "3 Eier", "1 Prise Salz"],
              "instructions": [
                "Mehl, Milch, Eier und Salz glatt rühren.",
                "In einer heißen Pfanne goldbraun ausbacken."
              ]
            }
            """.trimIndent()

        val result = parser.parse(raw)
        assertTrue(result.isSuccess)
        val draft = result.getOrThrow()

        assertEquals("Klassische Pfannkuchen", draft.name)
        assertEquals("Schnelle dünne Eierkuchen für die ganze Familie", draft.description)
        assertEquals(4, draft.servings)
        assertEquals(10, draft.prepTimeMinutes)
        assertEquals(20, draft.cookTimeMinutes)
        assertEquals(30, draft.totalTimeMinutes)
        assertEquals("Hauptgericht", draft.category)
        assertEquals(listOf("Vegetarisch", "Schnell"), draft.keywords)
        assertEquals(listOf("Pfanne", "Schneebesen"), draft.tools)
        assertEquals(listOf("250 g Mehl", "400 ml Milch", "3 Eier", "1 Prise Salz"), draft.ingredients)
        assertEquals(2, draft.instructions.size)
    }

    @Test
    fun `strips think tags and markdown code fences around JSON`() {
        val raw =
            """
            <think>
            Let me inspect the cookbook page carefully. Title is Käsekuchen.
            </think>
            ```json
            {
              "name": "Käsekuchen",
              "description": "",
              "servings": 12,
              "prepTimeMinutes": 25,
              "cookTimeMinutes": 60,
              "totalTimeMinutes": null,
              "category": "Kuchen",
              "keywords": [],
              "tools": [],
              "ingredients": ["- 500 g Quark", "• 150 g Zucker"],
              "instructions": ["1. Alle Zutaten verrühren.", "2) Bei 180 °C 60 Minuten backen."]
            }
            ```
            """.trimIndent()

        val draft = parser.parse(raw).getOrThrow()
        assertEquals("Käsekuchen", draft.name)
        assertEquals(12, draft.servings)
        assertEquals(25, draft.prepTimeMinutes)
        assertEquals(60, draft.cookTimeMinutes)
        // Computed fallback from prep + cook when totalTimeMinutes is null
        assertEquals(85, draft.totalTimeMinutes)
        assertEquals(listOf("500 g Quark", "150 g Zucker"), draft.ingredients)
        assertEquals(
            listOf("Alle Zutaten verrühren.", "Bei 180 °C 60 Minuten backen."),
            draft.instructions,
        )
    }

    @Test
    fun `parses localized and ISO-8601 duration formats and string servings`() {
        val raw =
            """
            {
              "title": "Rindergulasch",
              "servings": "4-6 Portionen",
              "prepTime": "25 Min.",
              "cookTime": "1 Std. 45 Min.",
              "totalTime": "PT2H10M0S",
              "ingredients": ["800 g Rindfleisch", "1 Prise Salz", "1 Prise Salz"],
              "instructions": ["Fleisch anbraten.", "Schmoren lassen."]
            }
            """.trimIndent()

        val draft = parser.parse(raw).getOrThrow()
        assertEquals("Rindergulasch", draft.name)
        assertEquals(4, draft.servings)
        assertEquals(25, draft.prepTimeMinutes)
        assertEquals(105, draft.cookTimeMinutes)
        assertEquals(130, draft.totalTimeMinutes)
        // Duplicate ingredients across recipe sections are preserved
        assertEquals(listOf("800 g Rindfleisch", "1 Prise Salz", "1 Prise Salz"), draft.ingredients)
    }

    @Test
    fun `handles braces inside JSON strings correctly when extracting JSON`() {
        val raw =
            """
            Output:
            {"name":"Tarte {Special}","description":"Notes } here","servings":null,"prepTimeMinutes":null,"cookTimeMinutes":null,"totalTimeMinutes":null,"category":"","keywords":[],"tools":[],"ingredients":["1 egg"],"instructions":["Bake"]}
            Done.
            """.trimIndent()

        val draft = parser.parse(raw).getOrThrow()
        assertEquals("Tarte {Special}", draft.name)
        assertEquals("Notes } here", draft.description)
        assertNull(draft.servings)
        assertNull(draft.totalTimeMinutes)
    }

    @Test
    fun `clears description when model duplicates first instruction verbatim`() {
        val raw =
            """
            {
              "name": "Zimtsterne",
              "servings": null,
              "ingredients": ["250 g Haferflocken", "100 g Mehl"],
              "instructions": [
                "Einen Teil der Haferflocken in der Pfanne anrösten und mit den übrigen Zutaten verkneten.",
                "Bei 190 Grad 8-10 min backen."
              ],
              "description": "Einen Teil der Haferflocken in der Pfanne anrösten und mit den übrigen Zutaten verkneten.",
              "prepTimeMinutes": null,
              "cookTimeMinutes": 10,
              "totalTimeMinutes": null,
              "tools": ["Pfanne"],
              "category": "Gebäck",
              "keywords": ["Weihnachten", "Plätzchen"]
            }
            """.trimIndent()

        val draft = parser.parse(raw).getOrThrow()
        assertEquals("", draft.description)
        assertEquals(2, draft.instructions.size)
        assertNull(draft.prepTimeMinutes)
        assertEquals(10, draft.cookTimeMinutes)
        assertNull(draft.totalTimeMinutes)
        assertEquals(listOf("Pfanne"), draft.tools)
    }

    @Test
    fun `normalizes ingredient section headings and splits multi-ingredient lines safely`() {
        val raw =
            """
            {
              "name": "Zimtsterne",
              "servings": null,
              "ingredients": [
                "250 g Bütenzarte Köllnflocken",
                "1,5 EL Öl",
                "1 Zwiebel, fein gewürfelt",
                "100 g Nüsse (50 g Mandeln, 50 g Haselnüsse)",
                "Optional: 1 EL Rum",
                "Glasur: 1 Eiweiß, 1-2 EL Zitronensaft",
                "200 g Puderzucker",
                "1 TL Salz, ½ TL Pfeffer"
              ],
              "instructions": ["Alles verarbeiten."],
              "description": "",
              "prepTimeMinutes": null,
              "cookTimeMinutes": 10,
              "totalTimeMinutes": null,
              "tools": ["Pfanne"],
              "keywords": ["Plätzchen", "Weihnachten"],
              "category": "Gebäck"
            }
            """.trimIndent()

        val draft = parser.parse(raw).getOrThrow()
        assertEquals(
            listOf(
                "250 g Bütenzarte Köllnflocken",
                "1,5 EL Öl",
                "1 Zwiebel, fein gewürfelt",
                "100 g Nüsse (50 g Mandeln, 50 g Haselnüsse)",
                "Optional: 1 EL Rum",
                "## Glasur",
                "1 Eiweiß",
                "1-2 EL Zitronensaft",
                "200 g Puderzucker",
                "1 TL Salz",
                "½ TL Pfeffer",
            ),
            draft.ingredients,
        )
    }

    @Test
    fun `splits ampersand and und grouped ingredients with trailing quantities`() {
        assertEquals(
            listOf("300 g Mehl", "1 Pck. Backpulver"),
            parser.normalizeIngredients(listOf("Mehl & Backpulver (300g / 1 Pck.)")),
        )
        assertEquals(
            listOf("200 g Zucker", "1 Prise Salz"),
            parser.normalizeIngredients(listOf("Zucker und Salz (200 g / 1 Prise)")),
        )
        assertEquals(
            listOf("300 g Mehl", "1 Pck. Backpulver"),
            parser.normalizeIngredients(listOf("300g Mehl & 1Pck. Backpulver")),
        )
    }

    @Test
    fun `keeps quantity ranges and parenthesized sub-ingredients intact`() {
        val ingredients = listOf("100 g Nüsse (50 g Mandeln, 50 g Haselnüsse)", "2-3 EL Zitronensaft")
        assertEquals(ingredients, parser.normalizeIngredients(ingredients))

        val raw =
            """{"name":"Test","ingredients":"250 g Mehl; 200 g Zucker","instructions":["Backen."]}"""
        assertEquals(
            listOf("250 g Mehl", "200 g Zucker"),
            parser.parse(raw).getOrThrow().ingredients,
        )
    }

    @Test
    fun `normalizes standalone section labels and avoids duplicate markdown headings`() {
        val normalized =
            parser.normalizeIngredients(
                listOf(
                    "Für den Teig:",
                    "200 g Mehl",
                    "##Glasur:",
                    "Glasur: 1 Eiweiß, 1-2 EL Zitronensaft",
                ),
            )
        assertEquals(
            listOf(
                "## Für den Teig",
                "200 g Mehl",
                "## Glasur",
                "1 Eiweiß",
                "1-2 EL Zitronensaft",
            ),
            normalized,
        )
    }

    @Test
    fun `fails cleanly on empty recipe or invalid JSON`() {
        val noJson = parser.parse("No JSON at all")
        assertTrue(noJson.isFailure)
        assertEquals(
            "Model output did not contain a JSON object.",
            noJson.exceptionOrNull()?.message,
        )

        val truncatedJson = parser.parse("""{"name":"Pfannkuchen","ingredients":["250 g Mehl""")
        assertTrue(truncatedJson.isFailure)
        val truncatedMsg = truncatedJson.exceptionOrNull()?.message.orEmpty()
        assertTrue(
            "Expected truncated error message, got: $truncatedMsg",
            truncatedMsg.contains("cut off", ignoreCase = true) &&
                truncatedMsg.contains("token limit", ignoreCase = true),
        )
        assertEquals(
            ScannedRecipeParser.JsonExtractionResult.Truncated,
            parser.extractJsonObjectWithStatus("""{"name":"Pfannkuchen","ingredients":["250 g Mehl"""),
        )
        assertEquals(
            ScannedRecipeParser.JsonExtractionResult.NotFound,
            parser.extractJsonObjectWithStatus("No JSON at all"),
        )

        assertTrue(
            parser
                .parse(
                    """{"name":"","description":"","servings":null,"prepTimeMinutes":null,"cookTimeMinutes":null,"totalTimeMinutes":null,"category":"","keywords":[],"tools":[],"ingredients":[],"instructions":[]}""",
                ).isFailure,
        )
    }
}
