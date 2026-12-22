package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

data class ScannedRecipeDraft(
    val name: String = "",
    val description: String = "",
    val servings: Int? = null,
    val prepTimeMinutes: Int? = null,
    val cookTimeMinutes: Int? = null,
    val totalTimeMinutes: Int? = null,
    val category: String = "",
    val keywords: List<String> = emptyList(),
    val tools: List<String> = emptyList(),
    val ingredients: List<String> = emptyList(),
    val instructions: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() =
            name.isBlank() &&
                description.isBlank() &&
                ingredients.isEmpty() &&
                instructions.isEmpty()
}
