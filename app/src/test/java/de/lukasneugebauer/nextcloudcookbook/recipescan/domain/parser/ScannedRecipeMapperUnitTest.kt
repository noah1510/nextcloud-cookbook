package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

import de.lukasneugebauer.nextcloudcookbook.recipe.domain.model.DurationComponents
import de.lukasneugebauer.nextcloudcookbook.recipe.util.RecipeConstants.DEFAULT_YIELD
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.ScannedRecipeDraftStore
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScannedRecipeMapperUnitTest {
    @Test
    fun `maps ScannedRecipeDraft into RecipeDto and DurationComponents`() {
        val draft =
            ScannedRecipeDraft(
                name = "  Kartoffelsuppe  ",
                description = "Cremig und herzhaft",
                servings = 4,
                prepTimeMinutes = 15,
                cookTimeMinutes = 75,
                totalTimeMinutes = 90,
                category = "Suppen",
                keywords = listOf("Herbst", "Vegetarisch", "Herbst"),
                tools = listOf("Topf", "Pürierstab"),
                ingredients = listOf("1 kg Kartoffeln", "1 l Gemüsebrühe"),
                instructions = listOf("Kartoffeln schälen und würfeln.", "Weich kochen und pürieren."),
            )

        val prefilled = ScannedRecipeMapper.toPrefilledRecipeData(draft)

        assertEquals("Kartoffelsuppe", prefilled.recipeDto.name)
        assertEquals("Cremig und herzhaft", prefilled.recipeDto.description)
        assertEquals(4, prefilled.recipeDto.recipeYield)
        assertEquals("Suppen", prefilled.recipeDto.recipeCategory)
        assertEquals("Herbst,Vegetarisch", prefilled.recipeDto.keywords)
        assertEquals(listOf("Topf", "Pürierstab"), prefilled.recipeDto.tool)
        assertEquals(listOf("1 kg Kartoffeln", "1 l Gemüsebrühe"), prefilled.recipeDto.recipeIngredient)
        assertEquals(2, prefilled.recipeDto.recipeInstructions.size)

        assertEquals(DurationComponents(hours = "", minutes = "15"), prefilled.prepTime)
        assertEquals("PT0H15M0S", prefilled.recipeDto.prepTime)

        assertEquals(DurationComponents(hours = "1", minutes = "15"), prefilled.cookTime)
        assertEquals("PT1H15M0S", prefilled.recipeDto.cookTime)

        assertEquals(DurationComponents(hours = "1", minutes = "30"), prefilled.totalTime)
        assertEquals("PT1H30M0S", prefilled.recipeDto.totalTime)
    }

    @Test
    fun `handles missing optional fields and exact hour durations`() {
        val draft =
            ScannedRecipeDraft(
                name = "Brot",
                servings = null,
                prepTimeMinutes = 0,
                cookTimeMinutes = 60,
                totalTimeMinutes = null,
                keywords = emptyList(),
            )

        val prefilled = ScannedRecipeMapper.toPrefilledRecipeData(draft)

        assertEquals(DEFAULT_YIELD, prefilled.recipeDto.recipeYield)
        assertNull(prefilled.recipeDto.keywords)
        assertNull(prefilled.recipeDto.prepTime)
        assertEquals(DurationComponents(hours = "1", minutes = "0"), prefilled.cookTime)
        assertEquals("PT1H0M0S", prefilled.recipeDto.cookTime)
        assertNull(prefilled.recipeDto.totalTime)
    }

    @Test
    fun `draft store consumes stored draft exactly once`() {
        val store = ScannedRecipeDraftStore()
        val draft = ScannedRecipeDraft(name = "Pesto")

        val draftId = store.put(draft)
        assertEquals(draft, store.consume(draftId))
        assertNull(store.consume(draftId))
    }
}
