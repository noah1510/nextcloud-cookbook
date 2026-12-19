package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

import de.lukasneugebauer.nextcloudcookbook.recipe.data.dto.RecipeDto
import de.lukasneugebauer.nextcloudcookbook.recipe.domain.model.DurationComponents
import de.lukasneugebauer.nextcloudcookbook.recipe.util.RecipeConstants.DEFAULT_YIELD
import de.lukasneugebauer.nextcloudcookbook.recipe.util.emptyRecipeDto
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft

data class PrefilledRecipeData(
    val recipeDto: RecipeDto,
    val prepTime: DurationComponents,
    val cookTime: DurationComponents,
    val totalTime: DurationComponents,
)

/**
 * Maps a [ScannedRecipeDraft] into the [RecipeDto] and [DurationComponents] expected by
 * [de.lukasneugebauer.nextcloudcookbook.recipe.util.RecipeCreateEditViewModel].
 */
object ScannedRecipeMapper {
    fun toPrefilledRecipeData(draft: ScannedRecipeDraft): PrefilledRecipeData {
        val prepTime = minutesToDurationComponents(draft.prepTimeMinutes)
        val cookTime = minutesToDurationComponents(draft.cookTimeMinutes)
        val totalTime = minutesToDurationComponents(draft.totalTimeMinutes)

        val keywordsJoined =
            draft.keywords
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(separator = ",")
                .ifEmpty { null }

        val recipeDto =
            emptyRecipeDto().copy(
                name = draft.name.trim(),
                description = draft.description.trim(),
                prepTime = prepTime.toIsoStringOrNull(),
                cookTime = cookTime.toIsoStringOrNull(),
                totalTime = totalTime.toIsoStringOrNull(),
                recipeCategory = draft.category.trim(),
                keywords = keywordsJoined,
                recipeYield = draft.servings?.takeIf { it > 0 } ?: DEFAULT_YIELD,
                tool = draft.tools.map { it.trim() }.filter { it.isNotEmpty() },
                recipeIngredient = draft.ingredients.map { it.trim() }.filter { it.isNotEmpty() },
                recipeInstructions = draft.instructions.map { it.trim() }.filter { it.isNotEmpty() },
            )

        return PrefilledRecipeData(
            recipeDto = recipeDto,
            prepTime = prepTime,
            cookTime = cookTime,
            totalTime = totalTime,
        )
    }

    fun minutesToDurationComponents(totalMinutes: Int?): DurationComponents {
        if (totalMinutes == null || totalMinutes <= 0) {
            return DurationComponents()
        }
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return DurationComponents(
            hours = if (hours > 0) hours.toString() else "",
            minutes = if (minutes > 0 || hours == 0) minutes.toString() else "0",
        )
    }
}
