package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import android.net.Uri
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.jni.LlamaMtmdBridge
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmLocalTokenLimits
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingConfig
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
    ) {
        fun isNativeRuntimeAvailable(): Boolean = LlamaMtmdBridge.isNativeLibraryAvailable()

        suspend fun extractRecipe(
            imageUri: Uri,
            cropRect: CropRect,
            rotationDegrees: Int,
            modelSpec: VlmModelSpec,
            thinkingConfig: VlmThinkingConfig = VlmThinkingConfig(),
            maxOutputTokens: Int = VlmLocalTokenLimits.DEFAULT_OUTPUT_TOKENS,
            existingCategories: List<String> = emptyList(),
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
                    val thinkingPreviewBuffer = StringBuilder()
                    val previewBuffer = StringBuilder()
                    val nThreads = selectOptimalThreadCount()
                    val sampling = modelSpec.samplingConfig
                    val useThinking = modelSpec.supportsThinking && thinkingConfig.enabled
                    val effectiveMaxTokens = VlmLocalTokenLimits.clampOutputTokens(maxOutputTokens)
                    val effectiveMaxThinkingTokens =
                        if (useThinking) {
                            VlmLocalTokenLimits.clampThinkingTokens(thinkingConfig.maxThinkingTokens)
                        } else {
                            0
                        }
                    val nCtx =
                        computeContextTokens(
                            maxOutputTokens = effectiveMaxTokens,
                            maxThinkingTokens = effectiveMaxThinkingTokens,
                        )
                    val assistantPrefix =
                        if (useThinking) {
                            modelSpec.enableThinkingPrefix
                        } else {
                            modelSpec.disableThinkingPrefix
                        }

                    val rawJson =
                        LlamaMtmdBridge.extractRecipeJson(
                            modelPath = paths.modelPath,
                            mmprojPath = paths.mmprojPath,
                            rgbBytes = preparedImage.rgbBytes,
                            imageWidth = preparedImage.width,
                            imageHeight = preparedImage.height,
                            systemPrompt = RecipeJsonGrammar.SYSTEM_PROMPT,
                            userPrompt = RecipeJsonGrammar.buildUserPrompt(existingCategories),
                            assistantPrefix = assistantPrefix,
                            gbnfGrammar = RecipeJsonGrammar.GBNF,
                            nThreads = nThreads,
                            nCtx = nCtx,
                            temperature = sampling.temperature,
                            topK = sampling.topK,
                            topP = sampling.topP,
                            minP = sampling.minP,
                            repeatPenalty = sampling.repeatPenalty,
                            maxTokens = effectiveMaxTokens,
                            thinkingStopMarker = if (useThinking) modelSpec.thinkingStopMarker else "",
                            maxThinkingTokens = effectiveMaxThinkingTokens,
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

                                            LlamaMtmdBridge.STAGE_THINKING -> {
                                                if (tokenPiece.isNotEmpty()) {
                                                    thinkingPreviewBuffer.append(tokenPiece)
                                                }
                                                onProgress(
                                                    VlmInferenceProgress.Thinking(
                                                        tokensGenerated = tokensGenerated,
                                                        partialPreview =
                                                            thinkingPreviewBuffer.takeLast(PREVIEW_SNIPPET_LENGTH).toString(),
                                                    ),
                                                )
                                            }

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

        fun cancelExtraction() {
            LlamaMtmdBridge.cancelInference()
        }

        companion object {
            private const val MIN_CONTEXT_TOKENS = 4096
            private const val MAX_CONTEXT_TOKENS = 16384
            private const val PROMPT_AND_IMAGE_CONTEXT_HEADROOM = 2048
            private const val CONTEXT_ALIGNMENT = 512
            private const val PREVIEW_SNIPPET_LENGTH = 240

            internal fun computeContextTokens(
                maxOutputTokens: Int,
                maxThinkingTokens: Int,
            ): Int {
                val required = PROMPT_AND_IMAGE_CONTEXT_HEADROOM + maxOutputTokens + maxThinkingTokens
                val aligned = ((required + CONTEXT_ALIGNMENT - 1) / CONTEXT_ALIGNMENT) * CONTEXT_ALIGNMENT
                return aligned.coerceIn(MIN_CONTEXT_TOKENS, MAX_CONTEXT_TOKENS)
            }

            internal fun selectOptimalThreadCount(availableProcessors: Int = Runtime.getRuntime().availableProcessors()): Int =
                (availableProcessors / 2).coerceIn(2, 4)
        }
    }
