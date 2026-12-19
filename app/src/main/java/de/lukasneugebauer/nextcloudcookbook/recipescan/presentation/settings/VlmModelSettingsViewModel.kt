package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.VlmModelRepository
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import javax.inject.Inject

data class VlmModelSettingsUiState(
    val models: List<VlmModelSpec> = VlmModelCatalog.allModels,
    val selectedModelId: String = VlmModelCatalog.DEFAULT_MODEL_ID,
    val modelStates: Map<String, VlmModelDownloadState> = emptyMap(),
    val deviceCapability: DeviceCapabilityInfo? = null,
)

@HiltViewModel
class VlmModelSettingsViewModel
    @Inject
    constructor(
        private val modelRepository: VlmModelRepository,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                VlmModelSettingsUiState(
                    deviceCapability = modelRepository.getDeviceCapabilityInfo(),
                ),
            )
        val uiState: StateFlow<VlmModelSettingsUiState> = _uiState.asStateFlow()

        init {
            modelRepository.refreshInstalledStates()
            combine(
                modelRepository.selectedModelIdFlow,
                modelRepository.modelStates,
            ) { selectedModelId, states ->
                VlmModelSettingsUiState(
                    models = VlmModelCatalog.allModels,
                    selectedModelId = selectedModelId,
                    modelStates = states,
                    deviceCapability = modelRepository.getDeviceCapabilityInfo(),
                )
            }.onEach { updated ->
                _uiState.value = updated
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

        fun deleteModel(modelId: String) {
            viewModelScope.launch {
                modelRepository.deleteModel(modelId)
                _uiState.value =
                    _uiState.value.copy(
                        deviceCapability = modelRepository.getDeviceCapabilityInfo(),
                    )
            }
        }
    }
