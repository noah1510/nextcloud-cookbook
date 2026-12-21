package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.settings

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.presentation.MainGraph
import de.lukasneugebauer.nextcloudcookbook.core.presentation.components.DefaultOutlinedTextField
import de.lukasneugebauer.nextcloudcookbook.core.presentation.components.HideBottomNavigation
import de.lukasneugebauer.nextcloudcookbook.core.util.openInBrowser
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckId
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckResult
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckStatus
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmConfigurationTestState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingEffort

@Destination<MainGraph>
@Composable
fun AnimatedVisibilityScope.VlmModelSettingsScreen(
    navigator: DestinationsNavigator,
    viewModel: VlmModelSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    HideBottomNavigation()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.vlm_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = { navigator.navigateUp() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(id = R.string.common_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(dimensionResource(id = R.dimen.padding_m)),
            verticalArrangement = Arrangement.spacedBy(dimensionResource(id = R.dimen.padding_m)),
        ) {
            Text(
                text = stringResource(id = R.string.vlm_settings_privacy_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            uiState.deviceCapability?.let { capability ->
                DeviceReadinessCard(capability = capability)
            }

            OpenAiCompatibleSettingsCard(
                uiState = uiState,
                onBaseUrlChange = viewModel::onOpenAiBaseUrlChange,
                onApiKeyChange = viewModel::onOpenAiApiKeyChange,
                onModelIdChange = viewModel::onOpenAiModelIdChange,
                onLoadModelsClick = viewModel::loadOpenAiModels,
                onSelectModel = viewModel::selectOpenAiModel,
                onThinkingEnabledChange = viewModel::onOpenAiThinkingEnabledChange,
                onThinkingEffortChange = viewModel::onOpenAiThinkingEffortChange,
                onSaveAndUseClick = viewModel::saveAndUseOpenAi,
                onUseSavedClick = viewModel::useSavedOpenAi,
                onTestEndpointClick = viewModel::testOpenAiEndpoint,
                onCancelTestEndpointClick = viewModel::cancelOpenAiEndpointTest,
            )

            Text(
                text = stringResource(id = R.string.vlm_settings_models_section),
                style = MaterialTheme.typography.titleMedium,
            )

            LocalModelTestCard(
                selectedModel = VlmModelCatalog.findById(uiState.selectedModelId),
                thinkingConfig = uiState.localThinkingConfig,
                testState = uiState.localTest,
                onThinkingEnabledChange = viewModel::setLocalThinkingEnabled,
                onThinkingEffortChange = viewModel::setLocalThinkingEffort,
                onTestClick = viewModel::testSelectedLocalModel,
                onCancelTestClick = viewModel::cancelLocalModelTest,
            )

            uiState.models.forEach { spec ->
                val state = uiState.modelStates[spec.id] ?: VlmModelDownloadState.NotInstalled
                VlmModelCard(
                    spec = spec,
                    state = state,
                    isSelected = !uiState.useOpenAiCompatible && uiState.selectedModelId == spec.id,
                    capability = uiState.deviceCapability,
                    onDownloadClick = { viewModel.downloadModel(spec.id) },
                    onCancelClick = { viewModel.cancelDownload(spec.id) },
                    onSelectClick = { viewModel.selectModel(spec.id) },
                    onDeleteClick = { viewModel.deleteModel(spec.id) },
                    onLicenseClick = { spec.licenseUrl.toUri().openInBrowser(context) },
                )
            }
        }
    }
}

@Composable
internal fun OpenAiCompatibleSettingsCard(
    uiState: VlmModelSettingsUiState,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onModelIdChange: (String) -> Unit,
    onLoadModelsClick: () -> Unit,
    onSelectModel: (String) -> Unit,
    onThinkingEnabledChange: (Boolean) -> Unit,
    onThinkingEffortChange: (VlmThinkingEffort) -> Unit,
    onSaveAndUseClick: () -> Unit,
    onUseSavedClick: () -> Unit,
    onTestEndpointClick: () -> Unit,
    onCancelTestEndpointClick: () -> Unit,
) {
    var apiKeyVisible by rememberSaveable { mutableStateOf(false) }
    var showModelDialog by rememberSaveable { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(dimensionResource(id = R.dimen.padding_m)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(id = R.string.vlm_settings_openai_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (uiState.useOpenAiCompatible && uiState.savedOpenAiConfig.isConfigured) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(id = R.string.vlm_settings_openai_active),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            Text(
                text = stringResource(id = R.string.vlm_settings_openai_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            DefaultOutlinedTextField(
                value = uiState.openAiBaseUrlDraft,
                onValueChange = onBaseUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(text = stringResource(id = R.string.vlm_settings_openai_base_url_label)) },
                placeholder = { Text(text = stringResource(id = R.string.vlm_settings_openai_base_url_placeholder)) },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                singleLine = true,
            )
            Text(
                text = stringResource(id = R.string.vlm_settings_openai_base_url_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            DefaultOutlinedTextField(
                value = uiState.openAiApiKeyDraft,
                onValueChange = onApiKeyChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(text = stringResource(id = R.string.vlm_settings_openai_api_key_label)) },
                visualTransformation =
                    if (apiKeyVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                trailingIcon = {
                    IconButton(onClick = { apiKeyVisible = !apiKeyVisible }) {
                        Icon(
                            imageVector =
                                if (apiKeyVisible) {
                                    Icons.Filled.Visibility
                                } else {
                                    Icons.Filled.VisibilityOff
                                },
                            contentDescription =
                                stringResource(id = R.string.vlm_settings_openai_toggle_key_visibility),
                        )
                    }
                },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
                singleLine = true,
            )
            Text(
                text = stringResource(id = R.string.vlm_settings_openai_api_key_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            DefaultOutlinedTextField(
                value = uiState.openAiModelIdDraft,
                onValueChange = onModelIdChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(text = stringResource(id = R.string.vlm_settings_openai_model_label)) },
                placeholder = { Text(text = stringResource(id = R.string.vlm_settings_openai_model_placeholder)) },
                singleLine = true,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onLoadModelsClick,
                    enabled = !uiState.isLoadingOpenAiModels,
                    modifier = Modifier.weight(1f),
                ) {
                    if (uiState.isLoadingOpenAiModels) {
                        CircularProgressIndicator(
                            modifier =
                                Modifier
                                    .width(18.dp)
                                    .height(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(id = R.string.vlm_settings_openai_loading_models))
                    } else {
                        Text(text = stringResource(id = R.string.vlm_settings_openai_load_models))
                    }
                }
                if (uiState.availableOpenAiModels.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { showModelDialog = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text =
                                stringResource(
                                    id = R.string.vlm_settings_openai_select_model_button,
                                    uiState.availableOpenAiModels.size,
                                ),
                        )
                    }
                }
            }

            uiState.openAiModelsError?.let { error ->
                Text(
                    text = error.asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (uiState.selectedOpenAiModelSupportsThinking) {
                ThinkingSettingsSection(
                    thinkingEnabled = uiState.openAiThinkingEnabledDraft,
                    thinkingEffort = uiState.openAiThinkingEffortDraft,
                    supportedEfforts = VlmThinkingEffort.entries,
                    descriptionRes = R.string.vlm_settings_thinking_openai_description,
                    onThinkingEnabledChange = onThinkingEnabledChange,
                    onThinkingEffortChange = onThinkingEffortChange,
                )
            }

            if (uiState.savedOpenAiConfig.isConfigured) {
                Text(
                    text =
                        stringResource(
                            id = R.string.vlm_settings_openai_saved_summary,
                            uiState.savedOpenAiConfig.normalizedBaseUrl,
                            uiState.savedOpenAiConfig.modelId,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            uiState.openAiSaveError?.let { error ->
                Text(
                    text = error.asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            uiState.openAiStatusMessage?.let { message ->
                Text(
                    text = message.asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onSaveAndUseClick,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(id = R.string.vlm_settings_openai_save_and_use))
                }
                if (uiState.savedOpenAiConfig.isConfigured && !uiState.useOpenAiCompatible) {
                    OutlinedButton(
                        onClick = onUseSavedClick,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = stringResource(id = R.string.vlm_settings_openai_use_saved))
                    }
                }
            }

            ConfigurationTestActionButton(
                testState = uiState.openAiTest,
                startLabelRes = R.string.vlm_test_action_test_endpoint,
                onStartClick = onTestEndpointClick,
                onCancelClick = onCancelTestEndpointClick,
            )

            ConfigurationTestResults(state = uiState.openAiTest)
        }
    }

    if (showModelDialog) {
        AlertDialog(
            onDismissRequest = { showModelDialog = false },
            title = { Text(text = stringResource(id = R.string.vlm_settings_openai_select_model_title)) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(items = uiState.availableOpenAiModels) { modelId ->
                        ListItem(
                            headlineContent = { Text(text = modelId) },
                            modifier =
                                Modifier.clickable {
                                    onSelectModel(modelId)
                                    showModelDialog = false
                                },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModelDialog = false }) {
                    Text(text = stringResource(id = R.string.common_close))
                }
            },
        )
    }
}

@Composable
internal fun LocalModelTestCard(
    selectedModel: VlmModelSpec,
    thinkingConfig: VlmThinkingConfig,
    testState: VlmConfigurationTestState,
    onThinkingEnabledChange: (Boolean) -> Unit,
    onThinkingEffortChange: (VlmThinkingEffort) -> Unit,
    onTestClick: () -> Unit,
    onCancelTestClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(dimensionResource(id = R.dimen.padding_m)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(id = R.string.vlm_test_section_local),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(id = R.string.vlm_test_local_selected_model, selectedModel.displayName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (selectedModel.supportsThinking) {
                ThinkingSettingsSection(
                    thinkingEnabled = thinkingConfig.enabled,
                    thinkingEffort = thinkingConfig.effort,
                    supportedEfforts = selectedModel.supportedThinkingEfforts,
                    descriptionRes = R.string.vlm_settings_thinking_local_description,
                    onThinkingEnabledChange = onThinkingEnabledChange,
                    onThinkingEffortChange = onThinkingEffortChange,
                )
            }
            ConfigurationTestActionButton(
                testState = testState,
                startLabelRes = R.string.vlm_test_action_test_local,
                onStartClick = onTestClick,
                onCancelClick = onCancelTestClick,
            )
            ConfigurationTestResults(state = testState)
        }
    }
}

@Composable
private fun ThinkingSettingsSection(
    thinkingEnabled: Boolean,
    thinkingEffort: VlmThinkingEffort,
    supportedEfforts: List<VlmThinkingEffort>,
    @StringRes descriptionRes: Int,
    onThinkingEnabledChange: (Boolean) -> Unit,
    onThinkingEffortChange: (VlmThinkingEffort) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(id = R.string.vlm_settings_thinking_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(id = descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = thinkingEnabled,
                onCheckedChange = onThinkingEnabledChange,
            )
        }

        if (thinkingEnabled && supportedEfforts.isNotEmpty()) {
            Text(
                text = stringResource(id = R.string.vlm_settings_thinking_effort_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                supportedEfforts.forEach { effort ->
                    FilterChip(
                        selected = thinkingEffort == effort,
                        onClick = { onThinkingEffortChange(effort) },
                        label = { Text(text = stringResource(id = thinkingEffortLabelRes(effort))) },
                    )
                }
            }
        }
    }
}

@StringRes
private fun thinkingEffortLabelRes(effort: VlmThinkingEffort): Int =
    when (effort) {
        VlmThinkingEffort.LOW -> R.string.vlm_settings_thinking_effort_low
        VlmThinkingEffort.MEDIUM -> R.string.vlm_settings_thinking_effort_medium
        VlmThinkingEffort.HIGH -> R.string.vlm_settings_thinking_effort_high
    }

@Composable
private fun ConfigurationTestActionButton(
    testState: VlmConfigurationTestState,
    @StringRes startLabelRes: Int,
    onStartClick: () -> Unit,
    onCancelClick: () -> Unit,
) {
    if (testState.isRunning) {
        OutlinedButton(
            onClick = onCancelClick,
            enabled = !testState.isCancelling,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (testState.isCancelling) {
                CircularProgressIndicator(
                    modifier =
                        Modifier
                            .width(18.dp)
                            .height(18.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(id = R.string.vlm_test_action_cancelling))
            } else {
                Icon(imageVector = Icons.Default.Close, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(id = R.string.vlm_test_action_cancel))
            }
        }
    } else {
        OutlinedButton(
            onClick = onStartClick,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text = stringResource(id = startLabelRes))
        }
    }
}

@Composable
internal fun ConfigurationTestResults(state: VlmConfigurationTestState) {
    if (state.checks.isEmpty()) return
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        state.checks.forEach { check ->
            ConfigurationCheckRow(check = check)
        }
    }
}

@Composable
private fun ConfigurationCheckRow(check: VlmCheckResult) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        when (check.status) {
            VlmCheckStatus.Running -> {
                CircularProgressIndicator(
                    modifier =
                        Modifier
                            .width(18.dp)
                            .height(18.dp),
                    strokeWidth = 2.dp,
                )
            }

            else -> {
                val (icon, tint) =
                    when (check.status) {
                        VlmCheckStatus.Passed ->
                            Icons.Default.CheckCircle to MaterialTheme.colorScheme.primary
                        VlmCheckStatus.Failed ->
                            Icons.Default.Error to MaterialTheme.colorScheme.error
                        VlmCheckStatus.Warning ->
                            Icons.Default.Warning to MaterialTheme.colorScheme.error
                        else ->
                            Icons.Default.RadioButtonUnchecked to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(id = checkTitleRes(check.id)),
                style = MaterialTheme.typography.titleSmall,
                color =
                    if (check.status == VlmCheckStatus.Skipped) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
            )
            check.detail?.let { detail ->
                Text(
                    text = detail.asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (check.status == VlmCheckStatus.Failed || check.status == VlmCheckStatus.Warning) {
                check.remediation?.let { remediation ->
                    Text(
                        text = remediation.asString(),
                        style = MaterialTheme.typography.bodySmall,
                        color =
                            if (check.status == VlmCheckStatus.Failed) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            },
                    )
                }
            }
        }
    }
}

@StringRes
private fun checkTitleRes(id: VlmCheckId): Int =
    when (id) {
        VlmCheckId.OpenAiUrl -> R.string.vlm_test_check_openai_url_title
        VlmCheckId.OpenAiEndpoint -> R.string.vlm_test_check_openai_endpoint_title
        VlmCheckId.OpenAiModel -> R.string.vlm_test_check_openai_model_title
        VlmCheckId.OpenAiApiKey -> R.string.vlm_test_check_openai_api_key_title
        VlmCheckId.OpenAiVision -> R.string.vlm_test_check_openai_vision_title
        VlmCheckId.LocalRuntime -> R.string.vlm_test_check_local_runtime_title
        VlmCheckId.LocalModelInstalled -> R.string.vlm_test_check_local_installed_title
        VlmCheckId.LocalModelLoad -> R.string.vlm_test_check_local_load_title
        VlmCheckId.LocalInferenceDevice -> R.string.vlm_test_check_local_device_title
        VlmCheckId.LocalPerformance -> R.string.vlm_test_check_local_performance_title
    }

@Composable
internal fun DeviceReadinessCard(capability: DeviceCapabilityInfo) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Column(
            modifier = Modifier.padding(dimensionResource(id = R.dimen.padding_m)),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(id = R.string.vlm_settings_device_readiness),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(id = R.string.vlm_settings_device_ram, capability.totalRamGb),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = stringResource(id = R.string.vlm_settings_device_storage, capability.availableStorageGb),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector =
                        if (capability.isNativeLibraryAvailable) {
                            Icons.Default.CheckCircle
                        } else {
                            Icons.Default.Warning
                        },
                    contentDescription = null,
                    tint =
                        if (capability.isNativeLibraryAvailable) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                )
                Text(
                    text =
                        stringResource(
                            id =
                                if (capability.isNativeLibraryAvailable) {
                                    R.string.vlm_settings_runtime_ready
                                } else {
                                    R.string.vlm_settings_runtime_missing
                                },
                        ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
internal fun VlmModelCard(
    spec: VlmModelSpec,
    state: VlmModelDownloadState,
    isSelected: Boolean,
    capability: DeviceCapabilityInfo?,
    onDownloadClick: () -> Unit,
    onCancelClick: () -> Unit,
    onSelectClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onLicenseClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(dimensionResource(id = R.dimen.padding_m)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = spec.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = spec.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (spec.isRecommended) {
                    AssistChip(
                        onClick = {},
                        label = { Text(text = stringResource(id = R.string.vlm_settings_recommended_badge)) },
                    )
                }
            }

            val sizeGb = spec.totalSizeBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
            Text(
                text =
                    stringResource(
                        id = R.string.vlm_settings_download_size,
                        sizeGb,
                    ) + " · " +
                        stringResource(
                            id = R.string.vlm_settings_ram_requirement,
                            spec.recommendedMinRamGb,
                        ),
                style = MaterialTheme.typography.bodySmall,
            )

            if (capability != null && !capability.hasRecommendedRamFor(spec)) {
                Text(
                    text = stringResource(id = R.string.recipe_scan_low_ram_warning, spec.recommendedMinRamGb),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (capability != null && state !is VlmModelDownloadState.Installed && !capability.hasSufficientStorageFor(spec)) {
                Text(
                    text = stringResource(id = R.string.recipe_scan_low_storage_warning, sizeGb),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            when (state) {
                is VlmModelDownloadState.NotInstalled -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onLicenseClick) {
                            Text(text = stringResource(id = R.string.vlm_settings_license_label, spec.licenseName))
                        }
                        Button(onClick = onDownloadClick) {
                            Icon(imageVector = Icons.Default.Download, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = stringResource(id = R.string.vlm_settings_action_download))
                        }
                    }
                }

                is VlmModelDownloadState.Downloading -> {
                    val percent = (state.progress * 100f).toInt()
                    Text(
                        text =
                            stringResource(
                                id = R.string.vlm_settings_status_downloading,
                                state.currentFileIndex,
                                state.totalFiles,
                                state.currentFileName,
                                percent,
                            ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        OutlinedButton(onClick = onCancelClick) {
                            Text(text = stringResource(id = R.string.recipe_scan_cancel))
                        }
                    }
                }

                is VlmModelDownloadState.Verifying -> {
                    Text(
                        text = stringResource(id = R.string.vlm_settings_status_verifying, state.currentFileName),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                is VlmModelDownloadState.Installed -> {
                    val onDiskGb = state.totalBytesOnDisk.toDouble() / (1024.0 * 1024.0 * 1024.0)
                    Text(
                        text = stringResource(id = R.string.vlm_settings_installed_size, onDiskGb),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isSelected) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = stringResource(id = R.string.vlm_settings_status_active),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            OutlinedButton(onClick = onSelectClick) {
                                Text(text = stringResource(id = R.string.vlm_settings_action_use))
                            }
                        }
                        TextButton(onClick = onDeleteClick) {
                            Icon(imageVector = Icons.Default.Delete, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = stringResource(id = R.string.vlm_settings_action_delete))
                        }
                    }
                }

                is VlmModelDownloadState.Error -> {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(onClick = onDownloadClick) {
                            Text(text = stringResource(id = R.string.error_retry))
                        }
                    }
                }
            }
        }
    }
}
