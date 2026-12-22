package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

sealed interface VlmInferenceProgress {
    data object PreparingImage : VlmInferenceProgress

    data class LoadingModel(
        val progress: Float,
    ) : VlmInferenceProgress

    data object EncodingImage : VlmInferenceProgress

    data object RequestingRemote : VlmInferenceProgress

    data class Thinking(
        val tokensGenerated: Int,
        val partialPreview: String,
    ) : VlmInferenceProgress

    data class Generating(
        val tokensGenerated: Int,
        val partialPreview: String,
    ) : VlmInferenceProgress

    data object ParsingResult : VlmInferenceProgress
}
