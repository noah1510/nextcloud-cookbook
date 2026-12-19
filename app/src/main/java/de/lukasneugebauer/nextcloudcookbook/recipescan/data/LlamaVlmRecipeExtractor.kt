package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import android.net.Uri
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.jni.LlamaMtmdBridge
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.VlmRecipeExtractor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeJsonGrammar
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.ScannedRecipeParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

class NativeVlmUnavailableException(
    message: String,
) : IllegalStateException(message)

class ModelNotInstalledException(
    message: String,
) : IllegalStateException(message)

@Singleton
class LlamaVlmRecipeExtractor
    @Inject
    constructor(
        private val modelRepository: VlmModelRepository,
        private val imagePreprocessor: VlmImagePreprocessor,
        private val parser: ScannedRecipeParser,
    ) : VlmRecipeExtractor {
        override fun isNativeRuntimeAvailable(): Boolean = LlamaMtmdBridge.isNativeLibraryAvailable()

        override suspend fun extractRecipe(
            imageUri: Uri,
            cropRect: CropRect,
            rotationDegrees: Int,
            modelSpec: VlmModelSpec,
            onProgress: (VlmInferenceProgress) -> Unit,
        ): Result<ScannedRecipeDraft> =
            withContext(Dispatchers.IO) {
                try {
                    if (!LlamaMtmdBridge.isNativeLibraryAvailable()) {
                        return@withContext Result.failure(
                            NativeVlmUnavailableException(
                                "Native llama.cpp multimodal runtime (libnc_cookbook_vlm.so) is not bundled in this APK. " +
                                    "Build the app with llama.cpp NDK sources enabled (see docs/vlm-recipe-scan.md).",
                            ),
                        )
                    }

                    val paths =
                        modelRepository.getInstalledModelPaths(modelSpec.id)
                            ?: return@withContext Result.failure(
                                ModelNotInstalledException("Model ${modelSpec.displayName} is not downloaded yet."),
                            )

                    coroutineContext.ensureActive()
                    onProgress(VlmInferenceProgress.PreparingImage)
                    val preparedImage =
                        imagePreprocessor.prepareImage(
                            uri = imageUri,
                            cropRect = cropRect,
                            userRotationDegrees = rotationDegrees,
                            maxDimension = modelSpec.maxImageDimension,
                        )

                    coroutineContext.ensureActive()
                    val previewBuffer = StringBuilder()
                    val nThreads = selectOptimalThreadCount()
                    val sampling = modelSpec.samplingConfig

                    val rawJson =
                        LlamaMtmdBridge.extractRecipeJson(
                            modelPath = paths.modelPath,
                            mmprojPath = paths.mmprojPath,
                            rgbBytes = preparedImage.rgbBytes,
                            imageWidth = preparedImage.width,
                            imageHeight = preparedImage.height,
                            systemPrompt = RecipeJsonGrammar.SYSTEM_PROMPT,
                            userPrompt = RecipeJsonGrammar.USER_PROMPT,
                            assistantPrefix = modelSpec.disableThinkingPrefix,
                            gbnfGrammar = RecipeJsonGrammar.GBNF,
                            nThreads = nThreads,
                            nCtx = DEFAULT_CONTEXT_TOKENS,
                            temperature = sampling.temperature,
                            topK = sampling.topK,
                            topP = sampling.topP,
                            minP = sampling.minP,
                            repeatPenalty = sampling.repeatPenalty,
                            maxTokens = sampling.maxTokens,
                            callback =
                                object : LlamaMtmdBridge.ProgressCallback {
                                    override fun onStage(
                                        stage: Int,
                                        progress: Float,
                                        tokensGenerated: Int,
                                        tokenPiece: String,
                                    ) {
                                        when (stage) {
                                            LlamaMtmdBridge.STAGE_LOADING_MODEL ->
                                                onProgress(VlmInferenceProgress.LoadingModel(progress))

                                            LlamaMtmdBridge.STAGE_ENCODING_IMAGE ->
                                                onProgress(VlmInferenceProgress.EncodingImage)

                                            LlamaMtmdBridge.STAGE_GENERATING -> {
                                                if (tokenPiece.isNotEmpty()) {
                                                    previewBuffer.append(tokenPiece)
                                                }
                                                onProgress(
                                                    VlmInferenceProgress.Generating(
                                                        tokensGenerated = tokensGenerated,
                                                        partialPreview = previewBuffer.takeLast(PREVIEW_SNIPPET_LENGTH).toString(),
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                },
                        )

                    coroutineContext.ensureActive()
                    onProgress(VlmInferenceProgress.ParsingResult)
                    Timber.d("VLM raw recipe JSON output length=${rawJson.length}")
                    parser.parse(rawJson)
                } catch (e: CancellationException) {
                    LlamaMtmdBridge.cancelInference()
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "VLM recipe extraction failed")
                    Result.failure(e)
                }
            }

        override fun cancelExtraction() {
            LlamaMtmdBridge.cancelInference()
        }

        companion object {
            private const val DEFAULT_CONTEXT_TOKENS = 4096
            private const val PREVIEW_SNIPPET_LENGTH = 240

            internal fun selectOptimalThreadCount(availableProcessors: Int = Runtime.getRuntime().availableProcessors()): Int =
                (availableProcessors / 2).coerceIn(2, 4)
        }
    }
