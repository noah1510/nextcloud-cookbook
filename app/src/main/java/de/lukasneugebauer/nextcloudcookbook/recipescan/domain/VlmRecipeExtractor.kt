package de.lukasneugebauer.nextcloudcookbook.recipescan.domain

import android.net.Uri
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSelection

interface VlmRecipeExtractor {
    fun isNativeRuntimeAvailable(): Boolean

    suspend fun extractRecipe(
        imageUri: Uri,
        cropRect: CropRect,
        rotationDegrees: Int,
        selection: VlmModelSelection,
        existingCategories: List<String> = emptyList(),
        onProgress: (VlmInferenceProgress) -> Unit,
    ): Result<ScannedRecipeDraft>

    fun cancelExtraction()
}
