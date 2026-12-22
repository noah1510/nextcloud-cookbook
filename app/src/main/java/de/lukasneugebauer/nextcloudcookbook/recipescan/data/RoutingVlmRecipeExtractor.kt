package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import android.net.Uri
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.VlmRecipeExtractor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSelection
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoutingVlmRecipeExtractor
    @Inject
    constructor(
        private val localExtractor: LlamaVlmRecipeExtractor,
        private val remoteExtractor: OpenAiVlmRecipeExtractor,
    ) : VlmRecipeExtractor {
        override fun isNativeRuntimeAvailable(): Boolean = localExtractor.isNativeRuntimeAvailable()

        override suspend fun extractRecipe(
            imageUri: Uri,
            cropRect: CropRect,
            rotationDegrees: Int,
            selection: VlmModelSelection,
            existingCategories: List<String>,
            onProgress: (VlmInferenceProgress) -> Unit,
        ): Result<ScannedRecipeDraft> =
            when (selection) {
                is VlmModelSelection.Local ->
                    localExtractor.extractRecipe(
                        imageUri = imageUri,
                        cropRect = cropRect,
                        rotationDegrees = rotationDegrees,
                        modelSpec = selection.spec,
                        thinkingConfig = selection.thinkingConfig,
                        maxOutputTokens = selection.maxOutputTokens,
                        existingCategories = existingCategories,
                        onProgress = onProgress,
                    )

                is VlmModelSelection.OpenAiCompatible ->
                    remoteExtractor.extractRecipe(
                        imageUri = imageUri,
                        cropRect = cropRect,
                        rotationDegrees = rotationDegrees,
                        config = selection.config,
                        existingCategories = existingCategories,
                        onProgress = onProgress,
                    )
            }

        override fun cancelExtraction() {
            localExtractor.cancelExtraction()
            remoteExtractor.cancelExtraction()
        }
    }
