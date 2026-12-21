package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.scan

import android.net.Uri
import de.lukasneugebauer.nextcloudcookbook.category.domain.repository.CategoryRepository
import de.lukasneugebauer.nextcloudcookbook.core.util.DataResult
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.ScannedRecipeDraftStore
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmImagePreprocessor
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmModelRepository
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.VlmRecipeExtractor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmLocalTokenLimits
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSelection
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.service.RecipeExtractionManager
import de.lukasneugebauer.nextcloudcookbook.recipescan.service.RecipeExtractionState
import de.lukasneugebauer.nextcloudcookbook.recipescan.service.RecipeScanServiceController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

private class StubRecipeExtractor(
    private val handler: suspend (onProgress: (VlmInferenceProgress) -> Unit) -> Result<ScannedRecipeDraft>,
) : VlmRecipeExtractor {
    override fun isNativeRuntimeAvailable(): Boolean = true

    override suspend fun extractRecipe(
        imageUri: Uri,
        cropRect: CropRect,
        rotationDegrees: Int,
        selection: VlmModelSelection,
        existingCategories: List<String>,
        onProgress: (VlmInferenceProgress) -> Unit,
    ): Result<ScannedRecipeDraft> = handler(onProgress)

    override fun cancelExtraction() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
class ScanRecipeViewModelUnitTest {
    private lateinit var modelRepository: VlmModelRepository
    private lateinit var imagePreprocessor: VlmImagePreprocessor
    private lateinit var categoryRepository: CategoryRepository
    private lateinit var serviceController: RecipeScanServiceController
    private lateinit var testUri: Uri

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())

        modelRepository = mock()
        imagePreprocessor = mock()
        categoryRepository = mock()
        serviceController = mock()
        testUri = mock()

        whenever(modelRepository.getDeviceCapabilityInfo()).thenReturn(
            DeviceCapabilityInfo(
                totalRamBytes = 8L * 1024 * 1024 * 1024,
                availableRamBytes = 4L * 1024 * 1024 * 1024,
                availableStorageBytes = 16L * 1024 * 1024 * 1024,
                supportedAbis = listOf("arm64-v8a"),
                isArm64Supported = true,
                isNativeLibraryAvailable = true,
            ),
        )
        whenever(modelRepository.allModelsFlow).thenReturn(MutableStateFlow(VlmModelCatalog.allModels))
        whenever(modelRepository.selectedModelIdFlow).thenReturn(MutableStateFlow(VlmModelCatalog.DEFAULT_MODEL_ID))
        whenever(modelRepository.localThinkingConfigFlow).thenReturn(MutableStateFlow(VlmThinkingConfig()))
        whenever(modelRepository.localMaxOutputTokensFlow).thenReturn(
            MutableStateFlow(VlmLocalTokenLimits.DEFAULT_OUTPUT_TOKENS),
        )
        whenever(modelRepository.modelStates).thenReturn(
            MutableStateFlow<Map<String, VlmModelDownloadState>>(
                mapOf(
                    VlmModelCatalog.DEFAULT_MODEL_ID to
                        VlmModelDownloadState.Installed(
                            modelId = VlmModelCatalog.DEFAULT_MODEL_ID,
                            totalBytesOnDisk = 1_000_000L,
                        ),
                ),
            ),
        )
        whenever(modelRepository.useOpenAiCompatibleFlow).thenReturn(MutableStateFlow(false))
        whenever(modelRepository.openAiConfigFlow).thenReturn(MutableStateFlow(OpenAiCompatibleConfig()))
        whenever(categoryRepository.getCategories()).thenReturn(flowOf(DataResult.Success(emptyList())))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `recreated ViewModel reconnects to ongoing background extraction and transitions to Extracted on completion`() =
        runTest {
            val gate = CompletableDeferred<Result<ScannedRecipeDraft>>()
            val recipeExtractor =
                StubRecipeExtractor { onProgress ->
                    onProgress(VlmInferenceProgress.EncodingImage)
                    gate.await()
                }

            val extractionManager =
                RecipeExtractionManager(
                    recipeExtractor = recipeExtractor,
                    draftStore = ScannedRecipeDraftStore(),
                    serviceController = serviceController,
                    applicationScope = this,
                )

            // Start extraction before a new ViewModel is created (simulating returning after app switch / activity recreation)
            extractionManager.startExtraction(
                imageUri = testUri,
                cropRect = CropRect.FULL,
                rotationDegrees = 0,
                selection = VlmModelSelection.Local(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0),
                existingCategories = emptyList(),
            )
            runCurrent()

            val viewModel =
                ScanRecipeViewModel(
                    modelRepository = modelRepository,
                    imagePreprocessor = imagePreprocessor,
                    extractionManager = extractionManager,
                    categoryRepository = categoryRepository,
                )
            runCurrent()

            val extractingStep = viewModel.uiState.value.step as? ScanRecipeStep.Extracting
            assertTrue(extractingStep != null)
            assertEquals(VlmInferenceProgress.EncodingImage, extractingStep?.progress)

            // Extraction completes while ViewModel observes manager
            gate.complete(Result.success(ScannedRecipeDraft(name = "Pasta")))
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.step is ScanRecipeStep.Extracted)
            viewModel.onExtractedNavigated()
            assertEquals(RecipeExtractionState.Idle, extractionManager.state.value)
        }

    @Test
    fun `clearing ViewModel does not cancel ongoing extraction`() =
        runTest {
            val gate = CompletableDeferred<Result<ScannedRecipeDraft>>()
            val recipeExtractor = StubRecipeExtractor { gate.await() }

            val extractionManager =
                RecipeExtractionManager(
                    recipeExtractor = recipeExtractor,
                    draftStore = ScannedRecipeDraftStore(),
                    serviceController = serviceController,
                    applicationScope = backgroundScope,
                )

            extractionManager.startExtraction(
                imageUri = testUri,
                cropRect = CropRect.FULL,
                rotationDegrees = 0,
                selection = VlmModelSelection.Local(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0),
                existingCategories = emptyList(),
            )
            runCurrent()

            val viewModel =
                ScanRecipeViewModel(
                    modelRepository = modelRepository,
                    imagePreprocessor = imagePreprocessor,
                    extractionManager = extractionManager,
                    categoryRepository = categoryRepository,
                )
            runCurrent()

            // Invoke protected onCleared via reflection to simulate ViewModel disposal
            val onCleared = ScanRecipeViewModel::class.java.getDeclaredMethod("onCleared")
            onCleared.isAccessible = true
            onCleared.invoke(viewModel)
            runCurrent()

            assertTrue(extractionManager.state.value is RecipeExtractionState.Running)
            verify(serviceController, never()).stopForegroundService()
        }

    @Test
    fun `active local selection propagates configured output and thinking token limits`() =
        runTest {
            whenever(modelRepository.localThinkingConfigFlow).thenReturn(
                MutableStateFlow(VlmThinkingConfig(enabled = true, maxThinkingTokens = 4096)),
            )
            whenever(modelRepository.localMaxOutputTokensFlow).thenReturn(MutableStateFlow(2048))

            val extractionManager =
                RecipeExtractionManager(
                    recipeExtractor = StubRecipeExtractor { Result.success(ScannedRecipeDraft(name = "Soup")) },
                    draftStore = ScannedRecipeDraftStore(),
                    serviceController = serviceController,
                    applicationScope = backgroundScope,
                )

            val viewModel =
                ScanRecipeViewModel(
                    modelRepository = modelRepository,
                    imagePreprocessor = imagePreprocessor,
                    extractionManager = extractionManager,
                    categoryRepository = categoryRepository,
                )
            runCurrent()

            val selection = viewModel.uiState.value.activeSelection as VlmModelSelection.Local
            assertEquals(2048, selection.maxOutputTokens)
            assertTrue(selection.thinkingConfig.enabled)
            assertEquals(4096, selection.thinkingConfig.maxThinkingTokens)
        }
}
