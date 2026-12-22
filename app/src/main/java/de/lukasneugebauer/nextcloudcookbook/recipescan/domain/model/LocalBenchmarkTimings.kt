package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

/**
 * Measured timings of a short local VLM inference run and the projected time for a
 * full recipe scan. Image encoding scales with the number of image patches, which grows
 * roughly with the pixel area of the input image.
 */
data class LocalBenchmarkTimings(
    val modelLoadMs: Long,
    val imageEncodeMs: Long,
    val generationMs: Long,
    val tokensGenerated: Int,
    val benchmarkImageDimension: Int,
    val targetImageDimension: Int,
    val expectedRecipeTokens: Int = DEFAULT_EXPECTED_RECIPE_TOKENS,
) {
    val tokensPerSecond: Double
        get() =
            if (generationMs > 0L && tokensGenerated > 0) {
                tokensGenerated.toDouble() * 1000.0 / generationMs.toDouble()
            } else {
                0.0
            }

    val isUsable: Boolean
        get() = tokensPerSecond > 0.0

    val estimatedImageEncodeMs: Double
        get() {
            val scale =
                (targetImageDimension.toDouble() / benchmarkImageDimension.coerceAtLeast(1).toDouble())
                    .coerceAtLeast(1.0)
            return imageEncodeMs.toDouble() * scale * scale
        }

    val estimatedExtractionMs: Double
        get() =
            if (isUsable) {
                expectedRecipeTokens.toDouble() * 1000.0 / tokensPerSecond
            } else {
                0.0
            }

    val estimatedTotalMs: Double
        get() = modelLoadMs.toDouble() + estimatedImageEncodeMs + estimatedExtractionMs

    val estimatedTotalSeconds: Double
        get() = estimatedTotalMs / 1000.0

    companion object {
        const val DEFAULT_EXPECTED_RECIPE_TOKENS = 450
    }
}
