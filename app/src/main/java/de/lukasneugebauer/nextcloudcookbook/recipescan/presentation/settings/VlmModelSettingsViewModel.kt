package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.util.UiText
import de.lukasneugebauer.nextcloudcookbook.core.util.asUiText
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.LocalConfigurationDiagnostics
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiCompatibleVlmClient
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.OpenAiConfigurationDiagnostics
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmModelRepository
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.jni.LlamaMtmdBridge
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmModelHelper
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmModelRecord
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmSourceType
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmValidationError
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmConfigurationCheckCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmConfigurationTestState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmLocalTokenLimits
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingEffort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CustomModelDialogState(
    val isVisible: Boolean = false,
    val sourceType: CustomVlmSourceType = CustomVlmSourceType.URL,
    val displayName: String = "",
    val modelUrl: String = "",
    val mmprojUrl: String = "",
    val modelSha256: String = "",
    val mmprojSha256: String = "",
    val modelUri: Uri? = null,
    val modelFileName: String = "",
    val mmprojUri: Uri? = null,
    val mmprojFileName: String = "",
    val maxImageDimension: String = CustomVlmModelRecord.DEFAULT_MAX_IMAGE_DIMENSION.toString(),
    val disableThinkingPrefix: String = "",
    val error: UiText? = null,
)

data class VlmModelSettingsUiState(
    val models: List<VlmModelSpec> = VlmModelCatalog.allModels,
    val selectedModelId: String = VlmModelCatalog.DEFAULT_MODEL_ID,
    val localThinkingConfig: VlmThinkingConfig = VlmThinkingConfig(),
    val localMaxOutputTokens: Int = VlmLocalTokenLimits.DEFAULT_OUTPUT_TOKENS,
    val localMaxOutputTokensInput: String = VlmLocalTokenLimits.DEFAULT_OUTPUT_TOKENS.toString(),
    val localMaxOutputTokensError: UiText? = null,
    val localMaxThinkingTokensInput: String = VlmLocalTokenLimits.DEFAULT_THINKING_TOKENS.toString(),
    val localMaxThinkingTokensError: UiText? = null,
    val modelStates: Map<String, VlmModelDownloadState> = emptyMap(),
    val deviceCapability: DeviceCapabilityInfo? = null,
    val useOpenAiCompatible: Boolean = false,
    val savedOpenAiConfig: OpenAiCompatibleConfig = OpenAiCompatibleConfig(),
    val openAiBaseUrlDraft: String = "",
    val openAiApiKeyDraft: String = "",
    val openAiModelIdDraft: String = "",
    val openAiThinkingEnabledDraft: Boolean = false,
    val openAiThinkingEffortDraft: VlmThinkingEffort = VlmThinkingEffort.MEDIUM,
    val availableOpenAiModels: List<String> = emptyList(),
    val openAiModelCapabilities: Map<String, Boolean?> = emptyMap(),
    val isLoadingOpenAiModels: Boolean = false,
    val openAiModelsError: UiText? = null,
    val openAiSaveError: UiText? = null,
    val openAiStatusMessage: UiText? = null,
    val openAiTest: VlmConfigurationTestState = VlmConfigurationTestState(),
    val localTest: VlmConfigurationTestState = VlmConfigurationTestState(),
    val customModelDialog: CustomModelDialogState = CustomModelDialogState(),
) {
    val selectedModel: VlmModelSpec
        get() = models.firstOrNull { it.id == selectedModelId } ?: VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0

    val selectedOpenAiModelSupportsThinking: Boolean
        get() = openAiModelCapabilities[openAiModelIdDraft.trim()] != false
}

private data class LocalModelSettingsSlice(
    val models: List<VlmModelSpec>,
    val selectedModelId: String,
    val localThinkingConfig: VlmThinkingConfig,
    val localMaxOutputTokens: Int,
)

private data class VlmModelSettingsSnapshot(
    val models: List<VlmModelSpec>,
    val selectedModelId: String,
    val localThinkingConfig: VlmThinkingConfig,
    val localMaxOutputTokens: Int,
    val modelStates: Map<String, VlmModelDownloadState>,
    val useOpenAiCompatible: Boolean,
    val openAiConfig: OpenAiCompatibleConfig,
)

@HiltViewModel
class VlmModelSettingsViewModel
    @Inject
    constructor(
        private val modelRepository: VlmModelRepository,
        private val openAiClient: OpenAiCompatibleVlmClient,
        private val openAiDiagnostics: OpenAiConfigurationDiagnostics,
        private val localDiagnostics: LocalConfigurationDiagnostics,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                VlmModelSettingsUiState(
                    deviceCapability = modelRepository.getDeviceCapabilityInfo(),
                ),
            )
        val uiState: StateFlow<VlmModelSettingsUiState> = _uiState.asStateFlow()

        private var openAiTestJob: Job? = null
        private var localTestJob: Job? = null
        private var hasLoadedLocalTokenLimits: Boolean = false

        init {
            modelRepository.refreshInstalledStates()
            viewModelScope.launch {
                val config = modelRepository.getOpenAiConfig()
                _uiState.update { current ->
                    current.copy(
                        openAiBaseUrlDraft = config.baseUrl,
                        openAiApiKeyDraft = config.apiKey,
                        openAiModelIdDraft = config.modelId,
                        openAiThinkingEnabledDraft = config.thinkingEnabled,
                        openAiThinkingEffortDraft = config.thinkingEffort,
                    )
                }
            }
            combine(
                combine(
                    modelRepository.allModelsFlow,
                    modelRepository.selectedModelIdFlow,
                    modelRepository.localThinkingConfigFlow,
                    modelRepository.localMaxOutputTokensFlow,
                ) { models, selectedModelId, localThinkingConfig, localMaxOutputTokens ->
                    LocalModelSettingsSlice(
                        models = models,
                        selectedModelId = selectedModelId,
                        localThinkingConfig = localThinkingConfig,
                        localMaxOutputTokens = localMaxOutputTokens,
                    )
                },
                modelRepository.modelStates,
                modelRepository.useOpenAiCompatibleFlow,
                modelRepository.openAiConfigFlow,
            ) { localSlice, modelStates, useOpenAiCompatible, openAiConfig ->
                VlmModelSettingsSnapshot(
                    models = localSlice.models,
                    selectedModelId = localSlice.selectedModelId,
                    localThinkingConfig = localSlice.localThinkingConfig,
                    localMaxOutputTokens = localSlice.localMaxOutputTokens,
                    modelStates = modelStates,
                    useOpenAiCompatible = useOpenAiCompatible,
                    openAiConfig = openAiConfig,
                )
            }.onEach { snapshot ->
                val initialSync = !hasLoadedLocalTokenLimits
                hasLoadedLocalTokenLimits = true
                _uiState.update { current ->
                    val nextOutputInput =
                        if (initialSync || current.localMaxOutputTokens != snapshot.localMaxOutputTokens) {
                            snapshot.localMaxOutputTokens.toString()
                        } else {
                            current.localMaxOutputTokensInput
                        }
                    val nextThinkingInput =
                        if (initialSync ||
                            current.localThinkingConfig.maxThinkingTokens != snapshot.localThinkingConfig.maxThinkingTokens
                        ) {
                            snapshot.localThinkingConfig.maxThinkingTokens.toString()
                        } else {
                            current.localMaxThinkingTokensInput
                        }
                    current.copy(
                        models = snapshot.models,
                        selectedModelId = snapshot.selectedModelId,
                        localThinkingConfig = snapshot.localThinkingConfig,
                        localMaxOutputTokens = snapshot.localMaxOutputTokens,
                        localMaxOutputTokensInput = nextOutputInput,
                        localMaxOutputTokensError =
                            if (initialSync || current.localMaxOutputTokens != snapshot.localMaxOutputTokens) {
                                null
                            } else {
                                current.localMaxOutputTokensError
                            },
                        localMaxThinkingTokensInput = nextThinkingInput,
                        localMaxThinkingTokensError =
                            if (initialSync ||
                                current.localThinkingConfig.maxThinkingTokens != snapshot.localThinkingConfig.maxThinkingTokens
                            ) {
                                null
                            } else {
                                current.localMaxThinkingTokensError
                            },
                        modelStates = snapshot.modelStates,
                        deviceCapability = modelRepository.getDeviceCapabilityInfo(),
                        useOpenAiCompatible = snapshot.useOpenAiCompatible,
                        savedOpenAiConfig = snapshot.openAiConfig,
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

        fun setLocalThinkingEnabled(enabled: Boolean) {
            viewModelScope.launch {
                modelRepository.setLocalThinkingEnabled(enabled)
            }
        }

        fun setLocalThinkingEffort(effort: VlmThinkingEffort) {
            viewModelScope.launch {
                modelRepository.setLocalThinkingEffort(effort)
            }
        }

        fun onLocalMaxOutputTokensInputChange(value: String) {
            val digitsOnly = value.filter { it.isDigit() }.take(5)
            val parsed = VlmLocalTokenLimits.parseOutputTokens(digitsOnly)
            if (parsed != null) {
                _uiState.update {
                    it.copy(
                        localMaxOutputTokens = parsed,
                        localMaxOutputTokensInput = digitsOnly,
                        localMaxOutputTokensError = null,
                    )
                }
                viewModelScope.launch {
                    modelRepository.setLocalMaxOutputTokens(parsed)
                }
            } else {
                _uiState.update {
                    it.copy(
                        localMaxOutputTokensInput = digitsOnly,
                        localMaxOutputTokensError =
                            UiText.StringResource(
                                R.string.vlm_settings_token_limit_range_error,
                                VlmLocalTokenLimits.MIN_OUTPUT_TOKENS,
                                VlmLocalTokenLimits.MAX_OUTPUT_TOKENS,
                            ),
                    )
                }
            }
        }

        fun selectLocalMaxOutputTokensPreset(tokens: Int) {
            val clamped = VlmLocalTokenLimits.clampOutputTokens(tokens)
            _uiState.update {
                it.copy(
                    localMaxOutputTokens = clamped,
                    localMaxOutputTokensInput = clamped.toString(),
                    localMaxOutputTokensError = null,
                )
            }
            viewModelScope.launch {
                modelRepository.setLocalMaxOutputTokens(clamped)
            }
        }

        fun onLocalMaxThinkingTokensInputChange(value: String) {
            val digitsOnly = value.filter { it.isDigit() }.take(5)
            val parsed = VlmLocalTokenLimits.parseThinkingTokens(digitsOnly)
            if (parsed != null) {
                _uiState.update {
                    it.copy(
                        localThinkingConfig = it.localThinkingConfig.copy(maxThinkingTokens = parsed),
                        localMaxThinkingTokensInput = digitsOnly,
                        localMaxThinkingTokensError = null,
                    )
                }
                viewModelScope.launch {
                    modelRepository.setLocalMaxThinkingTokens(parsed)
                }
            } else {
                _uiState.update {
                    it.copy(
                        localMaxThinkingTokensInput = digitsOnly,
                        localMaxThinkingTokensError =
                            UiText.StringResource(
                                R.string.vlm_settings_token_limit_range_error,
                                VlmLocalTokenLimits.MIN_THINKING_TOKENS,
                                VlmLocalTokenLimits.MAX_THINKING_TOKENS,
                            ),
                    )
                }
            }
        }

        fun selectLocalMaxThinkingTokensPreset(tokens: Int) {
            val clamped = VlmLocalTokenLimits.clampThinkingTokens(tokens)
            _uiState.update {
                it.copy(
                    localThinkingConfig = it.localThinkingConfig.copy(maxThinkingTokens = clamped),
                    localMaxThinkingTokensInput = clamped.toString(),
                    localMaxThinkingTokensError = null,
                )
            }
            viewModelScope.launch {
                modelRepository.setLocalMaxThinkingTokens(clamped)
            }
        }

        fun deleteModel(modelId: String) {
            viewModelScope.launch {
                modelRepository.deleteModel(modelId)
                _uiState.update {
                    it.copy(
                        deviceCapability = modelRepository.getDeviceCapabilityInfo(),
                    )
                }
            }
        }

        fun openAddCustomModelDialog() {
            _uiState.update {
                it.copy(
                    customModelDialog = CustomModelDialogState(isVisible = true),
                )
            }
        }

        fun dismissAddCustomModelDialog() {
            _uiState.update {
                it.copy(
                    customModelDialog = CustomModelDialogState(isVisible = false),
                )
            }
        }

        fun onCustomModelSourceTypeChange(sourceType: CustomVlmSourceType) {
            _uiState.update {
                it.copy(
                    customModelDialog =
                        it.customModelDialog.copy(
                            sourceType = sourceType,
                            error = null,
                        ),
                )
            }
        }

        fun onCustomModelDisplayNameChange(value: String) {
            _uiState.update {
                it.copy(
                    customModelDialog =
                        it.customModelDialog.copy(
                            displayName = value,
                            error = null,
                        ),
                )
            }
        }

        fun onCustomModelUrlChange(value: String) {
            _uiState.update {
                it.copy(
                    customModelDialog =
                        it.customModelDialog.copy(
                            modelUrl = value,
                            error = null,
                        ),
                )
            }
        }

        fun onCustomMmprojUrlChange(value: String) {
            _uiState.update {
                it.copy(
                    customModelDialog =
                        it.customModelDialog.copy(
                            mmprojUrl = value,
                            error = null,
                        ),
                )
            }
        }

        fun onCustomModelSha256Change(value: String) {
            _uiState.update {
                it.copy(
                    customModelDialog =
                        it.customModelDialog.copy(
                            modelSha256 = value,
                            error = null,
                        ),
                )
            }
        }

        fun onCustomMmprojSha256Change(value: String) {
            _uiState.update {
                it.copy(
                    customModelDialog =
                        it.customModelDialog.copy(
                            mmprojSha256 = value,
                            error = null,
                        ),
                )
            }
        }

        fun onCustomModelFilePicked(uri: Uri) {
            val fileName = modelRepository.resolveDisplayName(uri).orEmpty().ifBlank { "model.gguf" }
            _uiState.update { current ->
                val dialog = current.customModelDialog
                val suggestedName =
                    if (dialog.displayName.isBlank()) {
                        CustomVlmModelHelper.suggestDisplayNameFromFileName(fileName)
                    } else {
                        dialog.displayName
                    }
                current.copy(
                    customModelDialog =
                        dialog.copy(
                            displayName = suggestedName,
                            modelUri = uri,
                            modelFileName = fileName,
                            error = null,
                        ),
                )
            }
        }

        fun onCustomMmprojFilePicked(uri: Uri) {
            val fileName = modelRepository.resolveDisplayName(uri).orEmpty().ifBlank { "mmproj.gguf" }
            _uiState.update { current ->
                current.copy(
                    customModelDialog =
                        current.customModelDialog.copy(
                            mmprojUri = uri,
                            mmprojFileName = fileName,
                            error = null,
                        ),
                )
            }
        }

        fun onCustomMaxImageDimensionChange(value: String) {
            _uiState.update {
                it.copy(
                    customModelDialog =
                        it.customModelDialog.copy(
                            maxImageDimension = value,
                            error = null,
                        ),
                )
            }
        }

        fun onCustomDisableThinkingPrefixChange(value: String) {
            _uiState.update {
                it.copy(
                    customModelDialog =
                        it.customModelDialog.copy(
                            disableThinkingPrefix = value,
                            error = null,
                        ),
                )
            }
        }

        fun submitCustomModel() {
            val dialog = _uiState.value.customModelDialog
            val validationError =
                when (dialog.sourceType) {
                    CustomVlmSourceType.URL ->
                        CustomVlmModelHelper.validateUrlInput(
                            displayName = dialog.displayName,
                            modelUrl = dialog.modelUrl,
                            mmprojUrl = dialog.mmprojUrl,
                            modelSha256 = dialog.modelSha256,
                            mmprojSha256 = dialog.mmprojSha256,
                            maxImageDimensionInput = dialog.maxImageDimension,
                        )

                    CustomVlmSourceType.LOCAL_FILE ->
                        CustomVlmModelHelper.validateLocalFilesInput(
                            displayName = dialog.displayName,
                            hasModelFile = dialog.modelUri != null,
                            hasMmprojFile = dialog.mmprojUri != null,
                            maxImageDimensionInput = dialog.maxImageDimension,
                        )
                }

            if (validationError != null) {
                _uiState.update {
                    it.copy(
                        customModelDialog = dialog.copy(error = mapValidationError(validationError)),
                    )
                }
                return
            }

            val maxImageDimension =
                CustomVlmModelHelper.parseMaxImageDimension(dialog.maxImageDimension)
                    ?: CustomVlmModelRecord.DEFAULT_MAX_IMAGE_DIMENSION

            _uiState.update {
                it.copy(customModelDialog = CustomModelDialogState(isVisible = false))
            }

            viewModelScope.launch {
                when (dialog.sourceType) {
                    CustomVlmSourceType.URL -> {
                        modelRepository.addCustomUrlModel(
                            displayName = dialog.displayName,
                            modelUrl = dialog.modelUrl,
                            mmprojUrl = dialog.mmprojUrl,
                            modelSha256 = dialog.modelSha256,
                            mmprojSha256 = dialog.mmprojSha256,
                            maxImageDimension = maxImageDimension,
                            disableThinkingPrefix = dialog.disableThinkingPrefix,
                            startDownloadImmediately = true,
                        )
                    }

                    CustomVlmSourceType.LOCAL_FILE -> {
                        val modelUri = dialog.modelUri ?: return@launch
                        val mmprojUri = dialog.mmprojUri ?: return@launch
                        modelRepository.importCustomLocalModel(
                            displayName = dialog.displayName,
                            modelUri = modelUri,
                            mmprojUri = mmprojUri,
                            modelFileDisplayName = dialog.modelFileName.ifBlank { null },
                            mmprojFileDisplayName = dialog.mmprojFileName.ifBlank { null },
                            maxImageDimension = maxImageDimension,
                            disableThinkingPrefix = dialog.disableThinkingPrefix,
                        )
                    }
                }
            }
        }

        private fun mapValidationError(error: CustomVlmValidationError): UiText =
            when (error) {
                CustomVlmValidationError.DISPLAY_NAME_REQUIRED ->
                    UiText.StringResource(R.string.vlm_custom_error_name_required)
                CustomVlmValidationError.MODEL_URL_INVALID ->
                    UiText.StringResource(R.string.vlm_custom_error_model_url_invalid)
                CustomVlmValidationError.MMPROJ_URL_INVALID ->
                    UiText.StringResource(R.string.vlm_custom_error_mmproj_url_invalid)
                CustomVlmValidationError.MODEL_FILE_REQUIRED ->
                    UiText.StringResource(R.string.vlm_custom_error_model_file_required)
                CustomVlmValidationError.MMPROJ_FILE_REQUIRED ->
                    UiText.StringResource(R.string.vlm_custom_error_mmproj_file_required)
                CustomVlmValidationError.MODEL_SHA256_INVALID ->
                    UiText.StringResource(R.string.vlm_custom_error_model_sha256_invalid)
                CustomVlmValidationError.MMPROJ_SHA256_INVALID ->
                    UiText.StringResource(R.string.vlm_custom_error_mmproj_sha256_invalid)
                CustomVlmValidationError.MAX_IMAGE_DIMENSION_INVALID ->
                    UiText.StringResource(R.string.vlm_custom_error_max_image_dim_invalid)
            }

        fun onOpenAiBaseUrlChange(value: String) {
            _uiState.update {
                it.copy(
                    openAiBaseUrlDraft = value,
                    openAiSaveError = null,
                    openAiStatusMessage = null,
                    openAiModelsError = null,
                )
            }
        }

        fun onOpenAiApiKeyChange(value: String) {
            _uiState.update {
                it.copy(
                    openAiApiKeyDraft = value,
                    openAiSaveError = null,
                    openAiStatusMessage = null,
                    openAiModelsError = null,
                )
            }
        }

        fun onOpenAiModelIdChange(value: String) {
            _uiState.update {
                it.copy(
                    openAiModelIdDraft = value,
                    openAiSaveError = null,
                    openAiStatusMessage = null,
                )
            }
        }

        fun selectOpenAiModel(modelId: String) {
            _uiState.update {
                it.copy(
                    openAiModelIdDraft = modelId,
                    openAiSaveError = null,
                    openAiStatusMessage = null,
                )
            }
        }

        fun onOpenAiThinkingEnabledChange(enabled: Boolean) {
            _uiState.update {
                it.copy(
                    openAiThinkingEnabledDraft = enabled,
                    openAiSaveError = null,
                    openAiStatusMessage = null,
                )
            }
        }

        fun onOpenAiThinkingEffortChange(effort: VlmThinkingEffort) {
            _uiState.update {
                it.copy(
                    openAiThinkingEffortDraft = effort,
                    openAiSaveError = null,
                    openAiStatusMessage = null,
                )
            }
        }

        fun loadOpenAiModels() {
            val state = _uiState.value
            if (state.isLoadingOpenAiModels) return
            val config =
                OpenAiCompatibleConfig(
                    baseUrl = state.openAiBaseUrlDraft,
                    apiKey = state.openAiApiKeyDraft,
                    modelId = state.openAiModelIdDraft,
                )
            if (!config.isValidBaseUrl) {
                _uiState.update {
                    it.copy(
                        openAiModelsError = UiText.StringResource(R.string.vlm_settings_openai_invalid_url),
                        availableOpenAiModels = emptyList(),
                        openAiModelCapabilities = emptyMap(),
                    )
                }
                return
            }

            _uiState.update {
                it.copy(
                    isLoadingOpenAiModels = true,
                    openAiModelsError = null,
                )
            }
            viewModelScope.launch {
                openAiClient
                    .listModelsWithCapabilities(config)
                    .onSuccess { modelInfos ->
                        val models = modelInfos.map { it.id }
                        val capabilities = modelInfos.associate { it.id to it.supportsReasoningEffort }
                        _uiState.update { current ->
                            current.copy(
                                isLoadingOpenAiModels = false,
                                availableOpenAiModels = models,
                                openAiModelCapabilities = capabilities,
                                openAiModelsError =
                                    if (models.isEmpty()) {
                                        UiText.StringResource(R.string.vlm_settings_openai_no_models)
                                    } else {
                                        null
                                    },
                            )
                        }
                    }.onFailure { error ->
                        _uiState.update { current ->
                            current.copy(
                                isLoadingOpenAiModels = false,
                                availableOpenAiModels = emptyList(),
                                openAiModelCapabilities = emptyMap(),
                                openAiModelsError =
                                    (error.message ?: "Could not load models from the endpoint.").asUiText(),
                            )
                        }
                    }
            }
        }

        fun saveAndUseOpenAi() {
            val state = _uiState.value
            val baseUrl = state.openAiBaseUrlDraft.trim()
            val apiKey = state.openAiApiKeyDraft.trim()
            val modelId = state.openAiModelIdDraft.trim()
            val thinkingEnabled = state.selectedOpenAiModelSupportsThinking && state.openAiThinkingEnabledDraft
            val thinkingEffort = state.openAiThinkingEffortDraft
            val config =
                OpenAiCompatibleConfig(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    modelId = modelId,
                    thinkingEnabled = thinkingEnabled,
                    thinkingEffort = thinkingEffort,
                )
            val validationError =
                when {
                    !config.isValidBaseUrl -> UiText.StringResource(R.string.vlm_settings_openai_invalid_url)
                    modelId.isBlank() -> UiText.StringResource(R.string.vlm_settings_openai_model_required)
                    else -> null
                }
            if (validationError != null) {
                _uiState.update {
                    it.copy(
                        openAiSaveError = validationError,
                        openAiStatusMessage = null,
                    )
                }
                return
            }

            viewModelScope.launch {
                modelRepository.saveOpenAiCompatibleSettings(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    modelId = modelId,
                    thinkingEnabled = thinkingEnabled,
                    thinkingEffort = thinkingEffort,
                )
                modelRepository.activateOpenAiCompatible()
                _uiState.update {
                    it.copy(
                        openAiSaveError = null,
                        openAiStatusMessage = UiText.StringResource(R.string.vlm_settings_openai_saved),
                    )
                }
            }
        }

        fun useSavedOpenAi() {
            val saved = _uiState.value.savedOpenAiConfig
            if (!saved.isConfigured) {
                _uiState.update {
                    it.copy(
                        openAiSaveError = UiText.StringResource(R.string.vlm_settings_openai_not_configured),
                        openAiStatusMessage = null,
                    )
                }
                return
            }
            _uiState.update {
                it.copy(
                    openAiBaseUrlDraft = saved.baseUrl,
                    openAiApiKeyDraft = saved.apiKey,
                    openAiModelIdDraft = saved.modelId,
                    openAiThinkingEnabledDraft = saved.thinkingEnabled,
                    openAiThinkingEffortDraft = saved.thinkingEffort,
                    openAiSaveError = null,
                    openAiStatusMessage = null,
                )
            }
            viewModelScope.launch {
                modelRepository.activateOpenAiCompatible()
            }
        }

        fun testOpenAiEndpoint() {
            if (openAiTestJob?.isCompleted == false) return
            val state = _uiState.value
            val config =
                OpenAiCompatibleConfig(
                    baseUrl = state.openAiBaseUrlDraft,
                    apiKey = state.openAiApiKeyDraft,
                    modelId = state.openAiModelIdDraft,
                    thinkingEnabled = state.selectedOpenAiModelSupportsThinking && state.openAiThinkingEnabledDraft,
                    thinkingEffort = state.openAiThinkingEffortDraft,
                )
            _uiState.update {
                it.copy(
                    openAiTest =
                        VlmConfigurationTestState(
                            isRunning = true,
                            isCancelling = false,
                            checks = VlmConfigurationCheckCatalog.pending(VlmConfigurationCheckCatalog.openAiChecks),
                        ),
                )
            }
            openAiTestJob =
                viewModelScope.launch {
                    try {
                        val finalResults =
                            openAiDiagnostics.test(config) { checks ->
                                _uiState.update { current ->
                                    if (!current.openAiTest.isRunning || current.openAiTest.isCancelling) {
                                        current
                                    } else {
                                        current.copy(openAiTest = current.openAiTest.copy(checks = checks))
                                    }
                                }
                            }
                        coroutineContext.ensureActive()
                        _uiState.update {
                            it.copy(
                                openAiTest =
                                    VlmConfigurationTestState(
                                        isRunning = false,
                                        isCancelling = false,
                                        checks = finalResults,
                                    ),
                            )
                        }
                    } catch (e: CancellationException) {
                        _uiState.update { current ->
                            current.copy(
                                openAiTest =
                                    VlmConfigurationTestState(
                                        isRunning = false,
                                        isCancelling = false,
                                        checks =
                                            VlmConfigurationCheckCatalog.markCancelled(
                                                checks = current.openAiTest.checks,
                                                cancelledDetail = UiText.StringResource(R.string.vlm_test_cancelled_detail),
                                            ),
                                    ),
                            )
                        }
                        throw e
                    }
                }
        }

        fun cancelOpenAiEndpointTest() {
            val job = openAiTestJob ?: return
            if (job.isCompleted) return
            _uiState.update { current ->
                if (!current.openAiTest.isRunning || current.openAiTest.isCancelling) {
                    current
                } else {
                    current.copy(openAiTest = current.openAiTest.copy(isCancelling = true))
                }
            }
            job.cancel()
        }

        fun testSelectedLocalModel() {
            if (localTestJob?.isCompleted == false) return
            val spec = _uiState.value.selectedModel
            _uiState.update {
                it.copy(
                    localTest =
                        VlmConfigurationTestState(
                            isRunning = true,
                            isCancelling = false,
                            checks = VlmConfigurationCheckCatalog.pending(VlmConfigurationCheckCatalog.localChecks),
                        ),
                )
            }
            localTestJob =
                viewModelScope.launch {
                    try {
                        val finalResults =
                            localDiagnostics.test(spec) { checks ->
                                _uiState.update { current ->
                                    if (!current.localTest.isRunning || current.localTest.isCancelling) {
                                        current
                                    } else {
                                        current.copy(localTest = current.localTest.copy(checks = checks))
                                    }
                                }
                            }
                        coroutineContext.ensureActive()
                        _uiState.update {
                            it.copy(
                                localTest =
                                    VlmConfigurationTestState(
                                        isRunning = false,
                                        isCancelling = false,
                                        checks = finalResults,
                                    ),
                            )
                        }
                    } catch (e: CancellationException) {
                        _uiState.update { current ->
                            current.copy(
                                localTest =
                                    VlmConfigurationTestState(
                                        isRunning = false,
                                        isCancelling = false,
                                        checks =
                                            VlmConfigurationCheckCatalog.markCancelled(
                                                checks = current.localTest.checks,
                                                cancelledDetail = UiText.StringResource(R.string.vlm_test_cancelled_detail),
                                            ),
                                    ),
                            )
                        }
                        throw e
                    }
                }
        }

        fun cancelLocalModelTest() {
            val job = localTestJob ?: return
            if (job.isCompleted) return
            _uiState.update { current ->
                if (!current.localTest.isRunning || current.localTest.isCancelling) {
                    current
                } else {
                    current.copy(localTest = current.localTest.copy(isCancelling = true))
                }
            }
            LlamaMtmdBridge.cancelInference()
            job.cancel()
        }

        override fun onCleared() {
            if (localTestJob?.isCompleted == false) {
                LlamaMtmdBridge.cancelInference()
            }
            localTestJob?.cancel()
            openAiTestJob?.cancel()
            super.onCleared()
        }
    }
