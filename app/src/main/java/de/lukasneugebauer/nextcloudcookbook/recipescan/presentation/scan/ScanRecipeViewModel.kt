package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.scan

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.lukasneugebauer.nextcloudcookbook.category.domain.repository.CategoryRepository
import de.lukasneugebauer.nextcloudcookbook.core.util.DataResult
import de.lukasneugebauer.nextcloudcookbook.recipe.util.RecipeConstants.UNCATEGORIZED_RECIPE
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.ScannedRecipeDraftStore
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmImagePreprocessor
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmModelRepository
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.VlmRecipeExtractor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSelection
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
    val activeSelection: VlmModelSelection = VlmModelSelection.Local(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0),
    val isActiveModelReady: Boolean = false,
    val modelStates: Map<String, VlmModelDownloadState> = emptyMap(),
    val deviceCapability: DeviceCapabilityInfo? = null,
    val isSavedOpenAiConfigured: Boolean = false,
    val savedOpenAiModelId: String = "",
)

private data class ScanModelSnapshot(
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
        private val recipeExtractor: VlmRecipeExtractor,
        private val draftStore: ScannedRecipeDraftStore,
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
        private var extractionJob: Job? = null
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
                modelRepository.selectedModelIdFlow,
                modelRepository.modelStates,
                modelRepository.useOpenAiCompatibleFlow,
                modelRepository.openAiConfigFlow,
            ) { selectedId, states, useOpenAi, openAiConfig ->
                val (activeSelection, isReady) =
                    resolveActiveSelection(
                        selectedId = selectedId,
                        states = states,
                        useOpenAiCompatible = useOpenAi,
                        openAiConfig = openAiConfig,
                    )
                ScanModelSnapshot(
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
                        activeSelection = snapshot.activeSelection,
                        isActiveModelReady = snapshot.isReady,
                        modelStates = snapshot.modelStates,
                        deviceCapability = modelRepository.getDeviceCapabilityInfo(),
                        isSavedOpenAiConfigured = snapshot.isSavedOpenAiConfigured,
                        savedOpenAiModelId = snapshot.savedOpenAiModelId,
                    )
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
            cancelExtraction()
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

            val activeSelection = current.activeSelection
            extractionJob?.cancel()
            extractionJob =
                viewModelScope.launch {
                    _uiState.update {
                        it.copy(
                            step =
                                ScanRecipeStep.Extracting(
                                    imageUri = imageUri,
                                    cropRect = cropRect,
                                    rotationDegrees = rotationDegrees,
                                    progress = VlmInferenceProgress.PreparingImage,
                                ),
                        )
                    }

                    try {
                        val result =
                            recipeExtractor.extractRecipe(
                                imageUri = imageUri,
                                cropRect = cropRect,
                                rotationDegrees = rotationDegrees,
                                selection = activeSelection,
                                existingCategories = existingCategories,
                                onProgress = { progress ->
                                    _uiState.update { state ->
                                        val extracting = state.step as? ScanRecipeStep.Extracting ?: return@update state
                                        state.copy(step = extracting.copy(progress = progress))
                                    }
                                },
                            )

                        result
                            .onSuccess { draft ->
                                val draftId = draftStore.put(draft)
                                _uiState.update { it.copy(step = ScanRecipeStep.Extracted(draftId)) }
                            }.onFailure { throwable ->
                                _uiState.update {
                                    it.copy(
                                        step =
                                            ScanRecipeStep.Error(
                                                message = throwable.message ?: "Recipe extraction failed.",
                                                imageUri = imageUri,
                                                cropRect = cropRect,
                                                rotationDegrees = rotationDegrees,
                                            ),
                                    )
                                }
                            }
                    } catch (e: CancellationException) {
                        _uiState.update {
                            it.copy(
                                step =
                                    ScanRecipeStep.CropImage(
                                        imageUri = imageUri,
                                        previewBitmap = null,
                                        isLoadingPreview = true,
                                        previewError = null,
                                        cropRect = cropRect,
                                        rotationDegrees = rotationDegrees,
                                    ),
                            )
                        }
                        loadPreviewBitmap(imageUri, rotationDegrees)
                        throw e
                    }
                }
        }

        fun cancelExtraction() {
            recipeExtractor.cancelExtraction()
            extractionJob?.cancel()
            extractionJob = null
        }

        fun backToCropFromError() {
            val errorStep = _uiState.value.step as? ScanRecipeStep.Error ?: return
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
            selectedId: String,
            states: Map<String, VlmModelDownloadState>,
            useOpenAiCompatible: Boolean,
            openAiConfig: OpenAiCompatibleConfig,
        ): Pair<VlmModelSelection, Boolean> {
            if (useOpenAiCompatible && openAiConfig.isConfigured) {
                return VlmModelSelection.OpenAiCompatible(openAiConfig) to true
            }
            val selected = VlmModelCatalog.findById(selectedId)
            if (states[selected.id] is VlmModelDownloadState.Installed) {
                return VlmModelSelection.Local(selected) to true
            }
            val firstInstalled =
                VlmModelCatalog.allModels.firstOrNull { states[it.id] is VlmModelDownloadState.Installed }
            return if (firstInstalled != null) {
                VlmModelSelection.Local(firstInstalled) to true
            } else {
                VlmModelSelection.Local(selected) to false
            }
        }

        override fun onCleared() {
            super.onCleared()
            previewJob?.cancel()
            recipeExtractor.cancelExtraction()
        }
    }
