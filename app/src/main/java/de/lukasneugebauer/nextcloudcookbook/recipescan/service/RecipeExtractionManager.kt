package de.lukasneugebauer.nextcloudcookbook.recipescan.service

import android.net.Uri
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.ScannedRecipeDraftStore
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.VlmRecipeExtractor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

sealed interface RecipeExtractionState {
    data object Idle : RecipeExtractionState

    data class Running(
        val imageUri: Uri,
        val cropRect: CropRect,
        val rotationDegrees: Int,
        val selection: VlmModelSelection,
        val progress: VlmInferenceProgress,
    ) : RecipeExtractionState

    data class Succeeded(
        val draftId: String,
        val imageUri: Uri,
        val cropRect: CropRect,
        val rotationDegrees: Int,
        val recipeTitle: String?,
    ) : RecipeExtractionState

    data class Failed(
        val message: String,
        val imageUri: Uri,
        val cropRect: CropRect,
        val rotationDegrees: Int,
    ) : RecipeExtractionState

    data class Cancelled(
        val imageUri: Uri,
        val cropRect: CropRect,
        val rotationDegrees: Int,
    ) : RecipeExtractionState
}

@Singleton
class RecipeExtractionManager
    @Inject
    constructor(
        private val recipeExtractor: VlmRecipeExtractor,
        private val draftStore: ScannedRecipeDraftStore,
        private val serviceController: RecipeScanServiceController,
        private val applicationScope: CoroutineScope,
    ) {
        private val _state = MutableStateFlow<RecipeExtractionState>(RecipeExtractionState.Idle)
        val state: StateFlow<RecipeExtractionState> = _state.asStateFlow()

        private val activeRunId = AtomicLong(0L)
        private var extractionJob: Job? = null

        fun startExtraction(
            imageUri: Uri,
            cropRect: CropRect,
            rotationDegrees: Int,
            selection: VlmModelSelection,
            existingCategories: List<String>,
        ) {
            val runId = activeRunId.incrementAndGet()
            if (extractionJob?.isActive == true) {
                extractionJob?.cancel()
                recipeExtractor.cancelExtraction()
            }

            _state.value =
                RecipeExtractionState.Running(
                    imageUri = imageUri,
                    cropRect = cropRect,
                    rotationDegrees = rotationDegrees,
                    selection = selection,
                    progress = VlmInferenceProgress.PreparingImage,
                )
            serviceController.startForegroundService()

            extractionJob =
                applicationScope.launch {
                    try {
                        val result =
                            recipeExtractor.extractRecipe(
                                imageUri = imageUri,
                                cropRect = cropRect,
                                rotationDegrees = rotationDegrees,
                                selection = selection,
                                existingCategories = existingCategories,
                                onProgress = { progress ->
                                    if (activeRunId.get() != runId) return@extractRecipe
                                    _state.update { current ->
                                        val running = current as? RecipeExtractionState.Running ?: return@update current
                                        running.copy(progress = progress)
                                    }
                                },
                            )

                        if (activeRunId.get() != runId) return@launch

                        result
                            .onSuccess { draft ->
                                val draftId = draftStore.put(draft)
                                val title = draft.name.trim().ifEmpty { null }
                                _state.value =
                                    RecipeExtractionState.Succeeded(
                                        draftId = draftId,
                                        imageUri = imageUri,
                                        cropRect = cropRect,
                                        rotationDegrees = rotationDegrees,
                                        recipeTitle = title,
                                    )
                                serviceController.onExtractionFinished(
                                    succeeded = true,
                                    recipeTitle = title,
                                    errorMessage = null,
                                )
                            }.onFailure { throwable ->
                                val message = throwable.message ?: "Recipe extraction failed."
                                _state.value =
                                    RecipeExtractionState.Failed(
                                        message = message,
                                        imageUri = imageUri,
                                        cropRect = cropRect,
                                        rotationDegrees = rotationDegrees,
                                    )
                                serviceController.onExtractionFinished(
                                    succeeded = false,
                                    recipeTitle = null,
                                    errorMessage = message,
                                )
                            }
                    } catch (e: CancellationException) {
                        if (activeRunId.get() == runId) {
                            _state.value =
                                RecipeExtractionState.Cancelled(
                                    imageUri = imageUri,
                                    cropRect = cropRect,
                                    rotationDegrees = rotationDegrees,
                                )
                            serviceController.stopForegroundService()
                        }
                        throw e
                    } finally {
                        if (activeRunId.get() == runId) {
                            extractionJob = null
                        }
                    }
                }
        }

        fun cancelExtraction(clearState: Boolean = false) {
            val current = _state.value
            activeRunId.incrementAndGet()
            recipeExtractor.cancelExtraction()
            extractionJob?.cancel()
            extractionJob = null

            when {
                clearState -> _state.value = RecipeExtractionState.Idle
                current is RecipeExtractionState.Running ->
                    _state.value =
                        RecipeExtractionState.Cancelled(
                            imageUri = current.imageUri,
                            cropRect = current.cropRect,
                            rotationDegrees = current.rotationDegrees,
                        )
            }

            serviceController.stopForegroundService()
            serviceController.cancelResultNotification()
        }

        fun clearTerminalState() {
            if (_state.value !is RecipeExtractionState.Running) {
                _state.value = RecipeExtractionState.Idle
            }
            serviceController.cancelResultNotification()
        }

        fun dismissResultNotification() {
            serviceController.cancelResultNotification()
        }
    }
