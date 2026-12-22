package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeResponseValidatorUnitTest {
    private val validRecipeJson =
        """
        {
          "name": "Test Recipe",
          "description": "A simple test recipe",
          "servings": 2,
          "prepTimeMinutes": 5,
          "cookTimeMinutes": 5,
          "totalTimeMinutes": 10,
          "category": "Main",
          "keywords": ["quick"],
          "tools": ["pan"],
          "ingredients": ["2 eggs", "1 cup flour"],
          "instructions": ["Mix eggs and flour.", "Cook for 5 minutes."]
        }
        """.trimIndent()

    @Test
    fun `accepts schema-compliant recipe json`() {
        val result = RecipeResponseValidator.validate(validRecipeJson)
        assertTrue(result.isValid)
        assertTrue(result.schemaValid)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `accepts valid json wrapped in markdown fences and thinking`() {
        val raw = " thinkingLooking at the image.</think>\n```json\n$validRecipeJson\n```"
        assertTrue(RecipeResponseValidator.validate(raw).isValid)
    }

    @Test
    fun `rejects response without json object`() {
        val result = RecipeResponseValidator.validate("I cannot read this image.")
        assertFalse(result.isValid)
        assertFalse(result.schemaValid)
        assertEquals(listOf("Response did not contain a JSON object."), result.errors)
    }

    @Test
    fun `reports missing schema fields`() {
        val raw = """{"name":"Soup","ingredients":["water"],"instructions":["boil"]}"""
        val result = RecipeResponseValidator.validate(raw)
        assertFalse(result.isValid)
        assertFalse(result.schemaValid)
        assertTrue(result.errors.single().contains("missing fields:"))
        assertTrue(result.errors.single().contains("description"))
        assertTrue(result.errors.single().contains("servings"))
        assertTrue(result.errors.single().contains("keywords"))
    }

    @Test
    fun `reports invalid field types`() {
        val raw =
            """
            {
              "name": 42,
              "description": "desc",
              "servings": "two",
              "prepTimeMinutes": null,
              "cookTimeMinutes": null,
              "totalTimeMinutes": null,
              "category": "cat",
              "keywords": [],
              "tools": [],
              "ingredients": [1, 2],
              "instructions": ["step"]
            }
            """.trimIndent()
        val result = RecipeResponseValidator.validate(raw)
        assertFalse(result.isValid)
        assertFalse(result.schemaValid)
        assertTrue(result.errors.single().contains("invalid fields:"))
        assertTrue(result.errors.single().contains("name"))
        assertTrue(result.errors.single().contains("servings"))
        assertTrue(result.errors.single().contains("ingredients"))
    }

    @Test
    fun `marks schema-valid json with empty recipe content`() {
        val raw =
            """
            {
              "name": "",
              "description": "",
              "servings": null,
              "prepTimeMinutes": null,
              "cookTimeMinutes": null,
              "totalTimeMinutes": null,
              "category": "",
              "keywords": [],
              "tools": [],
              "ingredients": [],
              "instructions": []
            }
            """.trimIndent()
        val result = RecipeResponseValidator.validate(raw)
        assertFalse(result.isValid)
        assertTrue(result.schemaValid)
    }
}
