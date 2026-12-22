package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import android.net.Uri
import android.util.Base64
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.ScannedRecipeParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class OpenAiVlmRecipeExtractor
    @Inject
    constructor(
        private val imagePreprocessor: VlmImagePreprocessor,
        private val client: OpenAiCompatibleVlmClient,
        private val parser: ScannedRecipeParser,
    ) {
        suspend fun extractRecipe(
            imageUri: Uri,
            cropRect: CropRect,
            rotationDegrees: Int,
            config: OpenAiCompatibleConfig,
            existingCategories: List<String> = emptyList(),
            onProgress: (VlmInferenceProgress) -> Unit,
        ): Result<ScannedRecipeDraft> =
            withContext(Dispatchers.IO) {
                try {
                    if (!config.isConfigured) {
                        return@withContext Result.failure(
                            OpenAiCompatibleApiException("Configure an OpenAI-compatible endpoint and model first."),
                        )
                    }

                    onProgress(VlmInferenceProgress.PreparingImage)
                    val preparedImage =
                        imagePreprocessor.prepareImageForUpload(
                            uri = imageUri,
                            cropRect = cropRect,
                            userRotationDegrees = rotationDegrees,
                            maxDimension = REMOTE_MAX_IMAGE_DIMENSION,
                            jpegQuality = REMOTE_JPEG_QUALITY,
                        )

                    coroutineContext.ensureActive()
                    onProgress(VlmInferenceProgress.RequestingRemote)
                    val imageBase64 = Base64.encodeToString(preparedImage.jpegBytes, Base64.NO_WRAP)
                    val rawJson =
                        client.extractRecipeJson(
                            config = config,
                            imageBase64 = imageBase64,
                            existingCategories = existingCategories,
                        )

                    coroutineContext.ensureActive()
                    onProgress(VlmInferenceProgress.ParsingResult)
                    Timber.d("Remote VLM raw recipe JSON output length=${rawJson.length}")
                    parser.parse(rawJson)
                } catch (e: CancellationException) {
                    client.cancelActiveRequest()
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Remote VLM recipe extraction failed")
                    Result.failure(e)
                }
            }

        fun cancelExtraction() {
            client.cancelActiveRequest()
        }

        companion object {
            private const val REMOTE_MAX_IMAGE_DIMENSION = 1536
            private const val REMOTE_JPEG_QUALITY = 88
        }
    }
