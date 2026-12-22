package de.lukasneugebauer.nextcloudcookbook.core.domain.model

import androidx.compose.runtime.compositionLocalOf
import de.lukasneugebauer.nextcloudcookbook.core.util.Constants

data class Preferences(
    val isShowIngredientSyntaxIndicator: Boolean,
    val ncAccount: NcAccount,
    val recipeOfTheDay: RecipeOfTheDay,
    val allowSelfSignedCertificates: Boolean,
    val recipeImageUploadFolder: String = Constants.DEFAULT_RECIPE_IMAGE_UPLOAD_FOLDER,
    val selectedVlmModelId: String = Constants.DEFAULT_VLM_MODEL_ID,
    val localVlmThinkingEnabled: Boolean = false,
    val localVlmThinkingEffort: String = "medium",
    val localVlmMaxOutputTokens: Int = Constants.DEFAULT_LOCAL_VLM_MAX_OUTPUT_TOKENS,
    val localVlmMaxThinkingTokens: Int = Constants.DEFAULT_LOCAL_VLM_MAX_THINKING_TOKENS,
    val customVlmModelsJson: String = "",
    val openAiBaseUrl: String = "",
    val openAiApiKey: String = "",
    val openAiModelId: String = "",
    val openAiThinkingEnabled: Boolean = false,
    val openAiThinkingEffort: String = "medium",
    val useOpenAiCompatible: Boolean = false,
)

val LocalPreferences = compositionLocalOf<Preferences?> { null }
