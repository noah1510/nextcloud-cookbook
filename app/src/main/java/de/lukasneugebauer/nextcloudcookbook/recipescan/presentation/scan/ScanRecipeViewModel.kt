package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.scan

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.lukasneugebauer.nextcloudcookbook.category.domain.repository.CategoryRepository
import de.lukasneugebauer.nextcloudcookbook.core.util.DataResult
import de.lukasneugebauer.nextcloudcookbook.recipe.util.RecipeConstants.UNCATEGORIZED_RECIPE
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmImagePreprocessor
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmModelRepository
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSelection
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.service.RecipeExtractionManager
import de.lukasneugebauer.nextcloudcookbook.recipescan.service.RecipeExtractionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

sealed interface ScanRecipeStep {
    data object ModelRequired : ScanRecipeStep

    data object SelectImage : ScanRecipeStep

    data class CropImage(
        val imageUri: Uri,
        val previewBitmap: Bitmap?,
        val isLoadingPreview: Boolean = true,
        val previewError: String? = null,
        val cropRect: CropRect = CropRect.FULL,
        val rotationDegrees: Int = 0,
    ) : ScanRecipeStep

    data class Extracting(
        val imageUri: Uri,
        val cropRect: CropRect,
        val rotationDegrees: Int,
        val progress: VlmInferenceProgress,
        val modelDisplayName: String? = null,
    ) : ScanRecipeStep

    data class Extracted(
        val draftId: String,
    ) : ScanRecipeStep

    data class Error(
        val message: String,
        val imageUri: Uri? = null,
        val cropRect: CropRect = CropRect.FULL,
        val rotationDegrees: Int = 0,
    ) : ScanRecipeStep
}

data class ScanRecipeUiState(
    val step: ScanRecipeStep = ScanRecipeStep.ModelRequired,
    val models: List<VlmModelSpec> = VlmModelCatalog.allModels,
    val activeSelection: VlmModelSelection = VlmModelSelection.Local(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0),
    val isActiveModelReady: Boolean = false,
    val modelStates: Map<String, VlmModelDownloadState> = emptyMap(),
    val deviceCapability: DeviceCapabilityInfo? = null,
    val isSavedOpenAiConfigured: Boolean = false,
    val savedOpenAiModelId: String = "",
)

private data class LocalModelPreferences(
    val models: List<VlmModelSpec>,
    val selectedId: String,
    val localThinkingConfig: VlmThinkingConfig,
    val localMaxOutputTokens: Int,
)

private data class ScanModelSnapshot(
    val models: List<VlmModelSpec>,
    val activeSelection: VlmModelSelection,
    val isReady: Boolean,
    val modelStates: Map<String, VlmModelDownloadState>,
    val isSavedOpenAiConfigured: Boolean,
    val savedOpenAiModelId: String,
)

@HiltViewModel
class ScanRecipeViewModel
    @Inject
    constructor(
        private val modelRepository: VlmModelRepository,
        private val imagePreprocessor: VlmImagePreprocessor,
        private val extractionManager: RecipeExtractionManager,
        private val categoryRepository: CategoryRepository,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                ScanRecipeUiState(
                    deviceCapability = modelRepository.getDeviceCapabilityInfo(),
                ),
            )
        val uiState: StateFlow<ScanRecipeUiState> = _uiState.asStateFlow()

        private var previewJob: Job? = null
        private var existingCategories: List<String> = emptyList()

        init {
            modelRepository.refreshInstalledStates()
            categoryRepository
                .getCategories()
                .onEach { result ->
                    if (result is DataResult.Success) {
                        existingCategories =
                            result.data
                                .map { it.name.trim() }
                                .filter { it.isNotEmpty() && it != UNCATEGORIZED_RECIPE }
                    }
                }.launchIn(viewModelScope)
            combine(
                combine(
                    modelRepository.allModelsFlow,
                    modelRepository.selectedModelIdFlow,
                    modelRepository.localThinkingConfigFlow,
                    modelRepository.localMaxOutputTokensFlow,
                ) { models, selectedId, localThinkingConfig, localMaxOutputTokens ->
                    LocalModelPreferences(
                        models = models,
                        selectedId = selectedId,
                        localThinkingConfig = localThinkingConfig,
                        localMaxOutputTokens = localMaxOutputTokens,
                    )
                },
                modelRepository.modelStates,
                modelRepository.useOpenAiCompatibleFlow,
                modelRepository.openAiConfigFlow,
            ) { localPrefs, states, useOpenAi, openAiConfig ->
                val (activeSelection, isReady) =
                    resolveActiveSelection(
                        models = localPrefs.models,
                        selectedId = localPrefs.selectedId,
                        localThinkingConfig = localPrefs.localThinkingConfig,
                        localMaxOutputTokens = localPrefs.localMaxOutputTokens,
                        states = states,
                        useOpenAiCompatible = useOpenAi,
                        openAiConfig = openAiConfig,
                    )
                ScanModelSnapshot(
                    models = localPrefs.models,
                    activeSelection = activeSelection,
                    isReady = isReady,
                    modelStates = states,
                    isSavedOpenAiConfigured = openAiConfig.isConfigured,
                    savedOpenAiModelId = openAiConfig.modelId,
                )
            }.onEach { snapshot ->
                _uiState.update { current ->
                    val nextStep =
                        when {
                            !snapshot.isReady && current.step is ScanRecipeStep.SelectImage -> ScanRecipeStep.ModelRequired
                            snapshot.isReady && current.step is ScanRecipeStep.ModelRequired -> ScanRecipeStep.SelectImage
                            else -> current.step
                        }
                    current.copy(
                        step = nextStep,
                        models = snapshot.models,
                        activeSelection = snapshot.activeSelection,
                        isActiveModelReady = snapshot.isReady,
                        modelStates = snapshot.modelStates,
                        deviceCapability = modelRepository.getDeviceCapabilityInfo(),
                        isSavedOpenAiConfigured = snapshot.isSavedOpenAiConfigured,
                        savedOpenAiModelId = snapshot.savedOpenAiModelId,
                    )
                }
            }.launchIn(viewModelScope)

            extractionManager.state
                .onEach { extractionState ->
                    when (extractionState) {
                        is RecipeExtractionState.Idle -> {
                            _uiState.update { current ->
                                if (current.step is ScanRecipeStep.Extracting) {
                                    current.copy(
                                        step =
                                            if (current.isActiveModelReady) {
                                                ScanRecipeStep.SelectImage
                                            } else {
                                                ScanRecipeStep.ModelRequired
                                            },
                                    )
                                } else {
                                    current
                                }
                            }
                        }

                        is RecipeExtractionState.Running -> {
                            _uiState.update { current ->
                                current.copy(
                                    step =
                                        ScanRecipeStep.Extracting(
                                            imageUri = extractionState.imageUri,
                                            cropRect = extractionState.cropRect,
                                            rotationDegrees = extractionState.rotationDegrees,
                                            progress = extractionState.progress,
                                            modelDisplayName = extractionState.selection.displayName,
                                        ),
                                )
                            }
                        }

                        is RecipeExtractionState.Succeeded -> {
                            _uiState.update { current ->
                                current.copy(step = ScanRecipeStep.Extracted(extractionState.draftId))
                            }
                        }

                        is RecipeExtractionState.Failed -> {
                            _uiState.update { current ->
                                current.copy(
                                    step =
                                        ScanRecipeStep.Error(
                                            message = extractionState.message,
                                            imageUri = extractionState.imageUri,
                                            cropRect = extractionState.cropRect,
                                            rotationDegrees = extractionState.rotationDegrees,
                                        ),
                                )
                            }
                        }

                        is RecipeExtractionState.Cancelled -> {
                            _uiState.update { current ->
                                current.copy(
                                    step =
                                        ScanRecipeStep.CropImage(
                                            imageUri = extractionState.imageUri,
                                            previewBitmap = null,
                                            isLoadingPreview = true,
                                            previewError = null,
                                            cropRect = extractionState.cropRect,
                                            rotationDegrees = extractionState.rotationDegrees,
                                        ),
                                )
                            }
                            loadPreviewBitmap(extractionState.imageUri, extractionState.rotationDegrees)
                            extractionManager.clearTerminalState()
                        }
                    }
                }.launchIn(viewModelScope)
        }

        fun downloadModel(modelId: String) {
            modelRepository.startDownload(modelId)
        }

        fun cancelDownload(modelId: String) {
            modelRepository.cancelDownload(modelId)
        }

        fun selectModel(modelId: String) {
            viewModelScope.launch {
                modelRepository.selectModel(modelId)
            }
        }

        fun useOpenAiCompatible() {
            viewModelScope.launch {
                modelRepository.activateOpenAiCompatible()
            }
        }

        fun onImageSelected(uri: Uri) {
            previewJob?.cancel()
            extractionManager.clearTerminalState()
            _uiState.update {
                it.copy(
                    step =
                        ScanRecipeStep.CropImage(
                            imageUri = uri,
                            previewBitmap = null,
                            isLoadingPreview = true,
                            previewError = null,
                            cropRect = CropRect.FULL,
                            rotationDegrees = 0,
                        ),
                )
            }

            previewJob =
                viewModelScope.launch {
                    try {
                        val cachedUri = imagePreprocessor.persistImageToCache(sourceUri = uri)
                        val bitmap =
                            imagePreprocessor.loadPreviewBitmap(
                                uri = cachedUri,
                                userRotationDegrees = 0,
                            )
                        _uiState.update { current ->
                            if (current.step !is ScanRecipeStep.CropImage) return@update current
                            current.copy(
                                step =
                                    ScanRecipeStep.CropImage(
                                        imageUri = cachedUri,
                                        previewBitmap = bitmap,
                                        isLoadingPreview = false,
                                        previewError = null,
                                        cropRect = CropRect.FULL,
                                        rotationDegrees = 0,
                                    ),
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Timber.e(e, "Failed to load selected recipe photo preview from $uri")
                        _uiState.update { current ->
                            val cropStep = current.step as? ScanRecipeStep.CropImage ?: return@update current
                            current.copy(
                                step =
                                    cropStep.copy(
                                        previewBitmap = null,
                                        isLoadingPreview = false,
                                        previewError = e.message ?: e.javaClass.simpleName,
                                    ),
                            )
                        }
                    }
                }
        }

        fun updateCropRect(cropRect: CropRect) {
            _uiState.update { current ->
                val step = current.step as? ScanRecipeStep.CropImage ?: return@update current
                current.copy(step = step.copy(cropRect = cropRect.normalized()))
            }
        }

        fun resetCrop() {
            updateCropRect(CropRect.FULL)
        }

        fun rotateImageClockwise() {
            val step = _uiState.value.step as? ScanRecipeStep.CropImage ?: return
            if (step.isLoadingPreview) return
            val nextRotation = (step.rotationDegrees + 90) % 360
            _uiState.update {
                it.copy(
                    step =
                        step.copy(
                            rotationDegrees = nextRotation,
                            cropRect = CropRect.FULL,
                            isLoadingPreview = true,
                            previewError = null,
                        ),
                )
            }
            loadPreviewBitmap(uri = step.imageUri, rotationDegrees = nextRotation)
        }

        fun backToImageSelection() {
            previewJob?.cancel()
            extractionManager.cancelExtraction(clearState = true)
            _uiState.update { current ->
                current.copy(
                    step = if (current.isActiveModelReady) ScanRecipeStep.SelectImage else ScanRecipeStep.ModelRequired,
                )
            }
        }

        fun startExtraction() {
            val current = _uiState.value
            val (imageUri, cropRect, rotationDegrees) =
                when (val step = current.step) {
                    is ScanRecipeStep.CropImage -> {
                        if (step.isLoadingPreview || step.previewError != null) return
                        Triple(step.imageUri, step.cropRect, step.rotationDegrees)
                    }

                    is ScanRecipeStep.Error -> {
                        val uri = step.imageUri ?: return
                        Triple(uri, step.cropRect, step.rotationDegrees)
                    }

                    else -> return
                }

            extractionManager.startExtraction(
                imageUri = imageUri,
                cropRect = cropRect,
                rotationDegrees = rotationDegrees,
                selection = current.activeSelection,
                existingCategories = existingCategories,
            )
        }

        fun cancelExtraction() {
            extractionManager.cancelExtraction()
        }

        fun onExtractedNavigated() {
            extractionManager.clearTerminalState()
        }

        fun dismissResultNotification() {
            extractionManager.dismissResultNotification()
        }

        fun backToCropFromError() {
            val errorStep = _uiState.value.step as? ScanRecipeStep.Error ?: return
            extractionManager.clearTerminalState()
            val uri = errorStep.imageUri
            if (uri == null) {
                backToImageSelection()
                return
            }
            _uiState.update {
                it.copy(
                    step =
                        ScanRecipeStep.CropImage(
                            imageUri = uri,
                            previewBitmap = null,
                            isLoadingPreview = true,
                            previewError = null,
                            cropRect = errorStep.cropRect,
                            rotationDegrees = errorStep.rotationDegrees,
                        ),
                )
            }
            loadPreviewBitmap(uri, errorStep.rotationDegrees)
        }

        fun onErrorMessage(message: String) {
            _uiState.update { it.copy(step = ScanRecipeStep.Error(message = message)) }
        }

        private fun loadPreviewBitmap(
            uri: Uri,
            rotationDegrees: Int,
        ) {
            previewJob?.cancel()
            previewJob =
                viewModelScope.launch {
                    try {
                        val bitmap = imagePreprocessor.loadPreviewBitmap(uri = uri, userRotationDegrees = rotationDegrees)
                        _uiState.update { current ->
                            val cropStep = current.step as? ScanRecipeStep.CropImage ?: return@update current
                            if (cropStep.imageUri != uri || cropStep.rotationDegrees != rotationDegrees) {
                                return@update current
                            }
                            current.copy(
                                step =
                                    cropStep.copy(
                                        previewBitmap = bitmap,
                                        isLoadingPreview = false,
                                        previewError = null,
                                    ),
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Timber.e(e, "Failed to reload recipe photo preview from $uri")
                        _uiState.update { current ->
                            val cropStep = current.step as? ScanRecipeStep.CropImage ?: return@update current
                            if (cropStep.imageUri != uri || cropStep.rotationDegrees != rotationDegrees) {
                                return@update current
                            }
                            current.copy(
                                step =
                                    cropStep.copy(
                                        previewBitmap = null,
                                        isLoadingPreview = false,
                                        previewError = e.message ?: e.javaClass.simpleName,
                                    ),
                            )
                        }
                    }
                }
        }

        private fun resolveActiveSelection(
            models: List<VlmModelSpec>,
            selectedId: String,
            localThinkingConfig: VlmThinkingConfig,
            localMaxOutputTokens: Int,
            states: Map<String, VlmModelDownloadState>,
            useOpenAiCompatible: Boolean,
            openAiConfig: OpenAiCompatibleConfig,
        ): Pair<VlmModelSelection, Boolean> {
            if (useOpenAiCompatible && openAiConfig.isConfigured) {
                return VlmModelSelection.OpenAiCompatible(openAiConfig) to true
            }
            val selected = models.firstOrNull { it.id == selectedId } ?: VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0
            if (states[selected.id] is VlmModelDownloadState.Installed) {
                return VlmModelSelection.Local(selected, localThinkingConfig, localMaxOutputTokens) to true
            }
            val firstInstalled =
                models.firstOrNull { states[it.id] is VlmModelDownloadState.Installed }
            return if (firstInstalled != null) {
                VlmModelSelection.Local(firstInstalled, localThinkingConfig, localMaxOutputTokens) to true
            } else {
                VlmModelSelection.Local(selected, localThinkingConfig, localMaxOutputTokens) to false
            }
        }

        override fun onCleared() {
            super.onCleared()
            previewJob?.cancel()
        }
    }
