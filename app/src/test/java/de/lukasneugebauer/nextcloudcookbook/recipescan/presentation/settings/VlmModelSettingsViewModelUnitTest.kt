package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.settings

import android.net.Uri
import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.util.UiText
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.LocalConfigurationDiagnostics
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiCompatibleVlmClient
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiConfigurationDiagnostics
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiModelInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmModelRepository
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmModelRecord
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmSourceType
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckId
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckResult
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckStatus
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmLocalTokenLimits
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingEffort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class VlmModelSettingsViewModelUnitTest {
    private lateinit var modelRepository: VlmModelRepository
    private lateinit var openAiClient: OpenAiCompatibleVlmClient
    private lateinit var openAiDiagnostics: OpenAiConfigurationDiagnostics
    private lateinit var localDiagnostics: LocalConfigurationDiagnostics

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())

        modelRepository = mock()
        openAiClient = mock()
        openAiDiagnostics = mock()
        localDiagnostics = mock()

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
            MutableStateFlow<Map<String, VlmModelDownloadState>>(emptyMap()),
        )
        whenever(modelRepository.useOpenAiCompatibleFlow).thenReturn(MutableStateFlow(false))
        whenever(modelRepository.openAiConfigFlow).thenReturn(MutableStateFlow(OpenAiCompatibleConfig()))
        runBlocking {
            whenever(modelRepository.getOpenAiConfig()).thenReturn(OpenAiCompatibleConfig())
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `cancelLocalModelTest enters cancelling state, blocks restart until cleanup finishes, and marks unfinished checks cancelled`() =
        runTest {
            val cleanupGate = CompletableDeferred<Unit>()
            var invocationCount = 0

            localDiagnostics.stub {
                onBlocking { test(any(), any()) } doSuspendableAnswer { invocation ->
                    invocationCount++
                    val onUpdate = invocation.getArgument<(List<VlmCheckResult>) -> Unit>(1)
                    if (invocationCount == 1) {
                        onUpdate(
                            listOf(
                                VlmCheckResult(VlmCheckId.LocalRuntime, VlmCheckStatus.Passed),
                                VlmCheckResult(VlmCheckId.LocalModelInstalled, VlmCheckStatus.Passed),
                                VlmCheckResult(VlmCheckId.LocalModelLoad, VlmCheckStatus.Running),
                                VlmCheckResult(VlmCheckId.LocalInferenceDevice, VlmCheckStatus.Pending),
                                VlmCheckResult(VlmCheckId.LocalPerformance, VlmCheckStatus.Pending),
                            ),
                        )
                        try {
                            awaitCancellation()
                        } catch (e: CancellationException) {
                            withContext(NonCancellable) {
                                cleanupGate.await()
                                // Stray callback while cancelling should be ignored
                                onUpdate(
                                    listOf(
                                        VlmCheckResult(VlmCheckId.LocalRuntime, VlmCheckStatus.Passed),
                                        VlmCheckResult(VlmCheckId.LocalModelInstalled, VlmCheckStatus.Passed),
                                        VlmCheckResult(VlmCheckId.LocalModelLoad, VlmCheckStatus.Failed),
                                        VlmCheckResult(VlmCheckId.LocalInferenceDevice, VlmCheckStatus.Pending),
                                        VlmCheckResult(VlmCheckId.LocalPerformance, VlmCheckStatus.Pending),
                                    ),
                                )
                            }
                            throw e
                        }
                    } else {
                        listOf(
                            VlmCheckResult(VlmCheckId.LocalRuntime, VlmCheckStatus.Passed),
                        )
                    }
                }
            }

            val viewModel = createViewModel()
            runCurrent()

            viewModel.testSelectedLocalModel()
            runCurrent()

            assertTrue(viewModel.uiState.value.localTest.isRunning)
            assertFalse(viewModel.uiState.value.localTest.isCancelling)
            assertEquals(1, invocationCount)

            viewModel.cancelLocalModelTest()
            assertTrue(viewModel.uiState.value.localTest.isRunning)
            assertTrue(viewModel.uiState.value.localTest.isCancelling)

            // Attempting to restart before cleanup completes must be ignored.
            viewModel.testSelectedLocalModel()
            runCurrent()
            assertEquals(1, invocationCount)

            cleanupGate.complete(Unit)
            advanceUntilIdle()

            val afterCancel = viewModel.uiState.value.localTest
            assertFalse(afterCancel.isRunning)
            assertFalse(afterCancel.isCancelling)
            assertEquals(VlmCheckStatus.Passed, afterCancel.checks[0].status)
            assertEquals(VlmCheckStatus.Passed, afterCancel.checks[1].status)
            assertEquals(VlmCheckStatus.Skipped, afterCancel.checks[2].status)
            assertEquals(R.string.vlm_test_cancelled_detail, (afterCancel.checks[2].detail as UiText.StringResource).resId)
            assertEquals(VlmCheckStatus.Skipped, afterCancel.checks[3].status)
            assertEquals(R.string.vlm_test_cancelled_detail, (afterCancel.checks[3].detail as UiText.StringResource).resId)
            assertEquals(VlmCheckStatus.Skipped, afterCancel.checks[4].status)
            assertEquals(R.string.vlm_test_cancelled_detail, (afterCancel.checks[4].detail as UiText.StringResource).resId)

            // Restarting after cleanup completes works normally.
            viewModel.testSelectedLocalModel()
            advanceUntilIdle()
            assertEquals(2, invocationCount)
            assertFalse(viewModel.uiState.value.localTest.isRunning)
            assertEquals(1, viewModel.uiState.value.localTest.checks.size)
            val restartedFirstCheck =
                viewModel.uiState.value.localTest.checks
                    .first()
            assertEquals(VlmCheckStatus.Passed, restartedFirstCheck.status)
        }

    @Test
    fun `cancelOpenAiEndpointTest stops running test and marks remaining checks cancelled`() =
        runTest {
            var invocationCount = 0

            openAiDiagnostics.stub {
                onBlocking { test(any(), any()) } doSuspendableAnswer { invocation ->
                    invocationCount++
                    val onUpdate = invocation.getArgument<(List<VlmCheckResult>) -> Unit>(1)
                    if (invocationCount == 1) {
                        onUpdate(
                            listOf(
                                VlmCheckResult(VlmCheckId.OpenAiUrl, VlmCheckStatus.Passed),
                                VlmCheckResult(VlmCheckId.OpenAiEndpoint, VlmCheckStatus.Running),
                                VlmCheckResult(VlmCheckId.OpenAiModel, VlmCheckStatus.Pending),
                                VlmCheckResult(VlmCheckId.OpenAiApiKey, VlmCheckStatus.Pending),
                                VlmCheckResult(VlmCheckId.OpenAiVision, VlmCheckStatus.Pending),
                            ),
                        )
                        awaitCancellation()
                    } else {
                        listOf(
                            VlmCheckResult(VlmCheckId.OpenAiUrl, VlmCheckStatus.Passed),
                        )
                    }
                }
            }

            val viewModel = createViewModel()
            runCurrent()

            viewModel.testOpenAiEndpoint()
            runCurrent()
            assertTrue(viewModel.uiState.value.openAiTest.isRunning)
            assertFalse(viewModel.uiState.value.openAiTest.isCancelling)

            viewModel.cancelOpenAiEndpointTest()
            advanceUntilIdle()

            val afterCancel = viewModel.uiState.value.openAiTest
            assertFalse(afterCancel.isRunning)
            assertFalse(afterCancel.isCancelling)
            assertEquals(VlmCheckStatus.Passed, afterCancel.checks[0].status)
            assertEquals(VlmCheckStatus.Skipped, afterCancel.checks[1].status)
            assertEquals(R.string.vlm_test_cancelled_detail, (afterCancel.checks[1].detail as UiText.StringResource).resId)
            assertEquals(VlmCheckStatus.Skipped, afterCancel.checks[2].status)
            assertEquals(R.string.vlm_test_cancelled_detail, (afterCancel.checks[2].detail as UiText.StringResource).resId)

            viewModel.testOpenAiEndpoint()
            advanceUntilIdle()
            assertEquals(2, invocationCount)
            assertFalse(viewModel.uiState.value.openAiTest.isRunning)
        }

    @Test
    fun `persists local thinking toggle and updates OpenAI thinking capability visibility`() =
        runTest {
            whenever(openAiClient.listModelsWithCapabilities(any())).thenReturn(
                Result.success(
                    listOf(
                        OpenAiModelInfo(id = "reasoning-model", supportsReasoningEffort = true),
                        OpenAiModelInfo(id = "plain-model", supportsReasoningEffort = false),
                    ),
                ),
            )

            val viewModel = createViewModel()
            runCurrent()

            viewModel.setLocalThinkingEnabled(true)
            advanceUntilIdle()
            verify(modelRepository).setLocalThinkingEnabled(true)

            viewModel.onOpenAiBaseUrlChange("https://openrouter.ai/api/v1")
            viewModel.loadOpenAiModels()
            advanceUntilIdle()

            viewModel.selectOpenAiModel("plain-model")
            assertFalse(viewModel.uiState.value.selectedOpenAiModelSupportsThinking)

            viewModel.selectOpenAiModel("reasoning-model")
            assertTrue(viewModel.uiState.value.selectedOpenAiModelSupportsThinking)

            viewModel.onOpenAiThinkingEnabledChange(true)
            viewModel.onOpenAiThinkingEffortChange(VlmThinkingEffort.HIGH)
            viewModel.saveAndUseOpenAi()
            advanceUntilIdle()

            verify(modelRepository).saveOpenAiCompatibleSettings(
                baseUrl = "https://openrouter.ai/api/v1",
                apiKey = "",
                modelId = "reasoning-model",
                thinkingEnabled = true,
                thinkingEffort = VlmThinkingEffort.HIGH,
            )
        }

    @Test
    fun `validates and persists local output and thinking token limits`() =
        runTest {
            val viewModel = createViewModel()
            runCurrent()

            viewModel.selectLocalMaxOutputTokensPreset(2048)
            advanceUntilIdle()
            verify(modelRepository).setLocalMaxOutputTokens(2048)
            assertEquals("2048", viewModel.uiState.value.localMaxOutputTokensInput)
            assertEquals(null, viewModel.uiState.value.localMaxOutputTokensError)

            viewModel.onLocalMaxOutputTokensInputChange("50")
            advanceUntilIdle()
            assertEquals("50", viewModel.uiState.value.localMaxOutputTokensInput)
            assertEquals(
                R.string.vlm_settings_token_limit_range_error,
                (viewModel.uiState.value.localMaxOutputTokensError as UiText.StringResource).resId,
            )
            verify(modelRepository, never()).setLocalMaxOutputTokens(50)

            viewModel.onLocalMaxOutputTokensInputChange("3072")
            advanceUntilIdle()
            verify(modelRepository).setLocalMaxOutputTokens(3072)
            assertEquals(null, viewModel.uiState.value.localMaxOutputTokensError)

            viewModel.selectLocalMaxThinkingTokensPreset(4096)
            advanceUntilIdle()
            verify(modelRepository).setLocalMaxThinkingTokens(4096)
            assertEquals("4096", viewModel.uiState.value.localMaxThinkingTokensInput)
            assertEquals(null, viewModel.uiState.value.localMaxThinkingTokensError)

            viewModel.onLocalMaxThinkingTokensInputChange("10")
            advanceUntilIdle()
            assertEquals(
                R.string.vlm_settings_token_limit_range_error,
                (viewModel.uiState.value.localMaxThinkingTokensError as UiText.StringResource).resId,
            )
            verify(modelRepository, never()).setLocalMaxThinkingTokens(10)

            viewModel.onLocalMaxThinkingTokensInputChange("2500")
            advanceUntilIdle()
            verify(modelRepository).setLocalMaxThinkingTokens(2500)
            assertEquals(null, viewModel.uiState.value.localMaxThinkingTokensError)
        }

    @Test
    fun `submitCustomModel validates input and saves custom URL model`() =
        runTest {
            val viewModel = createViewModel()
            runCurrent()

            viewModel.openAddCustomModelDialog()
            assertTrue(viewModel.uiState.value.customModelDialog.isVisible)

            // Blank name triggers validation error and keeps dialog open
            viewModel.submitCustomModel()
            assertTrue(viewModel.uiState.value.customModelDialog.isVisible)
            assertEquals(
                R.string.vlm_custom_error_name_required,
                (viewModel.uiState.value.customModelDialog.error as UiText.StringResource).resId,
            )

            viewModel.onCustomModelDisplayNameChange("Custom Vision")
            viewModel.onCustomModelUrlChange("https://example.com/model.gguf")
            viewModel.onCustomMmprojUrlChange("https://example.com/mmproj.gguf")
            viewModel.onCustomMaxImageDimensionChange("768")
            viewModel.onCustomDisableThinkingPrefixChange("<think></think>")
            viewModel.submitCustomModel()
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.customModelDialog.isVisible)
            verify(modelRepository).addCustomUrlModel(
                displayName = eq("Custom Vision"),
                modelUrl = eq("https://example.com/model.gguf"),
                mmprojUrl = eq("https://example.com/mmproj.gguf"),
                modelSha256 = eq(""),
                mmprojSha256 = eq(""),
                maxImageDimension = eq(768),
                disableThinkingPrefix = eq("<think></think>"),
                startDownloadImmediately = eq(true),
            )
        }

    @Test
    fun `custom local file picker suggests display name and tests selected custom model`() =
        runTest {
            val customSpec =
                CustomVlmModelRecord(
                    id = "custom-imported-1234",
                    displayName = "Imported Model",
                    modelFileName = "my-vlm.gguf",
                    mmprojFileName = "my-mmproj.gguf",
                    sourceType = CustomVlmSourceType.LOCAL_FILE,
                ).toModelSpec()
            val allModelsFlow = MutableStateFlow(VlmModelCatalog.allModels + customSpec)
            val selectedFlow = MutableStateFlow(customSpec.id)
            whenever(modelRepository.allModelsFlow).thenReturn(allModelsFlow)
            whenever(modelRepository.selectedModelIdFlow).thenReturn(selectedFlow)

            val modelUri: Uri = mock()
            val mmprojUri: Uri = mock()
            whenever(modelRepository.resolveDisplayName(modelUri)).thenReturn("MyCustom-Q4_0.gguf")
            whenever(modelRepository.resolveDisplayName(mmprojUri)).thenReturn("mmproj-Q8_0.gguf")

            var testedSpec: VlmModelSpec? = null
            localDiagnostics.stub {
                onBlocking { test(any(), any()) } doSuspendableAnswer { invocation ->
                    testedSpec = invocation.getArgument(0)
                    listOf(VlmCheckResult(VlmCheckId.LocalRuntime, VlmCheckStatus.Passed))
                }
            }

            val viewModel = createViewModel()
            runCurrent()

            assertEquals(customSpec, viewModel.uiState.value.selectedModel)
            viewModel.testSelectedLocalModel()
            advanceUntilIdle()
            assertEquals(customSpec, testedSpec)

            viewModel.openAddCustomModelDialog()
            viewModel.onCustomModelSourceTypeChange(CustomVlmSourceType.LOCAL_FILE)
            viewModel.onCustomModelFilePicked(modelUri)
            assertEquals("MyCustom-Q4_0", viewModel.uiState.value.customModelDialog.displayName)
            viewModel.onCustomMmprojFilePicked(mmprojUri)
            viewModel.submitCustomModel()
            advanceUntilIdle()

            verify(modelRepository).importCustomLocalModel(
                displayName = eq("MyCustom-Q4_0"),
                modelUri = eq(modelUri),
                mmprojUri = eq(mmprojUri),
                modelFileDisplayName = eq("MyCustom-Q4_0.gguf"),
                mmprojFileDisplayName = eq("mmproj-Q8_0.gguf"),
                maxImageDimension = eq(CustomVlmModelRecord.DEFAULT_MAX_IMAGE_DIMENSION),
                disableThinkingPrefix = eq(""),
            )
        }

    private fun createViewModel(): VlmModelSettingsViewModel =
        VlmModelSettingsViewModel(
            modelRepository = modelRepository,
            openAiClient = openAiClient,
            openAiDiagnostics = openAiDiagnostics,
            localDiagnostics = localDiagnostics,
        )
}
