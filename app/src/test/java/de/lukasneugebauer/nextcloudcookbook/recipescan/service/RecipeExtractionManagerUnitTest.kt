package de.lukasneugebauer.nextcloudcookbook.recipescan.service

import android.net.Uri
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.ScannedRecipeDraftStore
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.VlmRecipeExtractor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

private class FakeVlmRecipeExtractor(
    private val handler: suspend (onProgress: (VlmInferenceProgress) -> Unit) -> Result<ScannedRecipeDraft>,
) : VlmRecipeExtractor {
    var cancelCalls: Int = 0
        private set

    override fun isNativeRuntimeAvailable(): Boolean = true

    override suspend fun extractRecipe(
        imageUri: Uri,
        cropRect: CropRect,
        rotationDegrees: Int,
        selection: VlmModelSelection,
        existingCategories: List<String>,
        onProgress: (VlmInferenceProgress) -> Unit,
    ): Result<ScannedRecipeDraft> = handler(onProgress)

    override fun cancelExtraction() {
        cancelCalls++
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeExtractionManagerUnitTest {
    private lateinit var draftStore: ScannedRecipeDraftStore
    private lateinit var serviceController: RecipeScanServiceController
    private lateinit var testUri: Uri

    private val selection = VlmModelSelection.Local(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0)

    @Before
    fun setUp() {
        draftStore = ScannedRecipeDraftStore()
        serviceController = mock()
        testUri = mock()
    }

    @Test
    fun `startExtraction starts foreground service, streams progress, stores draft, and finishes`() =
        runTest {
            val gate = CompletableDeferred<Result<ScannedRecipeDraft>>()
            val recipeExtractor =
                FakeVlmRecipeExtractor { onProgress ->
                    onProgress(VlmInferenceProgress.LoadingModel(0.5f))
                    onProgress(VlmInferenceProgress.Generating(tokensGenerated = 12, partialPreview = "{\"name\":"))
                    gate.await()
                }

            val manager =
                RecipeExtractionManager(
                    recipeExtractor = recipeExtractor,
                    draftStore = draftStore,
                    serviceController = serviceController,
                    applicationScope = this,
                )

            manager.startExtraction(
                imageUri = testUri,
                cropRect = CropRect.FULL,
                rotationDegrees = 90,
                selection = selection,
                existingCategories = listOf("Dessert"),
            )

            verify(serviceController).startForegroundService()
            runCurrent()

            val runningState = manager.state.value as? RecipeExtractionState.Running
            assertNotNull(runningState)
            assertEquals(
                VlmInferenceProgress.Generating(tokensGenerated = 12, partialPreview = "{\"name\":"),
                runningState?.progress,
            )

            gate.complete(Result.success(ScannedRecipeDraft(name = "Apple Pie")))
            advanceUntilIdle()

            val succeeded = manager.state.value as? RecipeExtractionState.Succeeded
            assertNotNull(succeeded)
            assertEquals("Apple Pie", succeeded?.recipeTitle)
            assertEquals("Apple Pie", draftStore.consume(succeeded!!.draftId)?.name)
            verify(serviceController).onExtractionFinished(
                succeeded = true,
                recipeTitle = "Apple Pie",
                errorMessage = null,
            )
        }

    @Test
    fun `startExtraction failure updates state and notifies service controller`() =
        runTest {
            val recipeExtractor =
                FakeVlmRecipeExtractor {
                    Result.failure(IllegalStateException("Inference failed"))
                }

            val manager =
                RecipeExtractionManager(
                    recipeExtractor = recipeExtractor,
                    draftStore = draftStore,
                    serviceController = serviceController,
                    applicationScope = this,
                )

            manager.startExtraction(
                imageUri = testUri,
                cropRect = CropRect.FULL,
                rotationDegrees = 0,
                selection = selection,
                existingCategories = emptyList(),
            )
            advanceUntilIdle()

            val failed = manager.state.value as? RecipeExtractionState.Failed
            assertNotNull("Expected Failed but was ${manager.state.value}", failed)
            assertEquals("Inference failed", failed?.message)
            verify(serviceController).onExtractionFinished(
                succeeded = false,
                recipeTitle = null,
                errorMessage = "Inference failed",
            )
        }

    @Test
    fun `cancelExtraction stops foreground service immediately and ignores late extractor failure`() =
        runTest {
            val lateResultGate = CompletableDeferred<Result<ScannedRecipeDraft>>()
            val recipeExtractor =
                FakeVlmRecipeExtractor {
                    try {
                        lateResultGate.await()
                    } catch (_: Throwable) {
                        // Simulate native JNI returning failure after cancel flag was set
                        Result.failure(RuntimeException("Inference cancelled"))
                    }
                }

            val manager =
                RecipeExtractionManager(
                    recipeExtractor = recipeExtractor,
                    draftStore = draftStore,
                    serviceController = serviceController,
                    applicationScope = this,
                )

            manager.startExtraction(
                imageUri = testUri,
                cropRect = CropRect.FULL,
                rotationDegrees = 180,
                selection = selection,
                existingCategories = emptyList(),
            )
            runCurrent()

            manager.cancelExtraction()

            val cancelled = manager.state.value as? RecipeExtractionState.Cancelled
            assertNotNull(cancelled)
            assertEquals(180, cancelled?.rotationDegrees)
            assertEquals(1, recipeExtractor.cancelCalls)
            verify(serviceController).stopForegroundService()
            verify(serviceController).cancelResultNotification()

            lateResultGate.complete(Result.failure(RuntimeException("Inference cancelled")))
            advanceUntilIdle()

            assertTrue(manager.state.value is RecipeExtractionState.Cancelled)
            verify(serviceController, never()).onExtractionFinished(any(), any(), any())
        }

    @Test
    fun `clearTerminalState resets non-running state to Idle without touching Running state`() =
        runTest {
            val gate = CompletableDeferred<Result<ScannedRecipeDraft>>()
            val recipeExtractor = FakeVlmRecipeExtractor { gate.await() }

            val manager =
                RecipeExtractionManager(
                    recipeExtractor = recipeExtractor,
                    draftStore = draftStore,
                    serviceController = serviceController,
                    applicationScope = this,
                )

            manager.startExtraction(
                imageUri = testUri,
                cropRect = CropRect.FULL,
                rotationDegrees = 0,
                selection = selection,
                existingCategories = emptyList(),
            )
            runCurrent()

            manager.clearTerminalState()
            assertTrue(manager.state.value is RecipeExtractionState.Running)

            gate.complete(Result.success(ScannedRecipeDraft(name = "Soup")))
            advanceUntilIdle()
            assertTrue(manager.state.value is RecipeExtractionState.Succeeded)

            manager.clearTerminalState()
            assertEquals(RecipeExtractionState.Idle, manager.state.value)
        }
}
