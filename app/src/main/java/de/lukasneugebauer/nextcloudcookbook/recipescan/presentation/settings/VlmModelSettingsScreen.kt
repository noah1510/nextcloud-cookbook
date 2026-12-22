package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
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
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.presentation.MainGraph
import de.lukasneugebauer.nextcloudcookbook.core.presentation.components.DefaultOutlinedTextField
import de.lukasneugebauer.nextcloudcookbook.core.presentation.components.HideBottomNavigation
import de.lukasneugebauer.nextcloudcookbook.core.util.UiText
import de.lukasneugebauer.nextcloudcookbook.core.util.openInBrowser
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmSourceType
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckId
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckResult
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckStatus
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmConfigurationTestState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmLocalTokenLimits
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
    val selectedModel = uiState.selectedModel
    val selectedModelState = uiState.modelStates[selectedModel.id] ?: VlmModelDownloadState.NotInstalled
    val preselectedModels = uiState.models.filterNot { it.isCustom }
    val installedCatalogCount =
        preselectedModels.count { uiState.modelStates[it.id] is VlmModelDownloadState.Installed }
    var catalogExpanded by rememberSaveable { mutableStateOf(false) }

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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(id = R.string.vlm_settings_models_section),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = viewModel::openAddCustomModelDialog) {
                    Icon(imageVector = Icons.Default.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(id = R.string.vlm_custom_add_button))
                }
            }

            VlmModelSelectorCombobox(
                models = uiState.models,
                selectedModel = selectedModel,
                modelStates = uiState.modelStates,
                onSelectModel = viewModel::selectModel,
            )

            VlmModelCard(
                spec = selectedModel,
                state = selectedModelState,
                isSelected = !uiState.useOpenAiCompatible && uiState.selectedModelId == selectedModel.id,
                capability = uiState.deviceCapability,
                onDownloadClick = { viewModel.downloadModel(selectedModel.id) },
                onCancelClick = { viewModel.cancelDownload(selectedModel.id) },
                onSelectClick = { viewModel.selectModel(selectedModel.id) },
                onDeleteClick = { viewModel.deleteModel(selectedModel.id) },
                onLicenseClick = {
                    if (selectedModel.licenseUrl.isNotBlank()) {
                        selectedModel.licenseUrl.toUri().openInBrowser(context)
                    }
                },
            )

            LocalModelTestCard(
                selectedModel = selectedModel,
                thinkingConfig = uiState.localThinkingConfig,
                maxOutputTokens = uiState.localMaxOutputTokens,
                maxOutputTokensInput = uiState.localMaxOutputTokensInput,
                maxOutputTokensError = uiState.localMaxOutputTokensError,
                maxThinkingTokensInput = uiState.localMaxThinkingTokensInput,
                maxThinkingTokensError = uiState.localMaxThinkingTokensError,
                testState = uiState.localTest,
                onThinkingEnabledChange = viewModel::setLocalThinkingEnabled,
                onThinkingEffortChange = viewModel::setLocalThinkingEffort,
                onMaxOutputTokensInputChange = viewModel::onLocalMaxOutputTokensInputChange,
                onSelectMaxOutputTokensPreset = viewModel::selectLocalMaxOutputTokensPreset,
                onMaxThinkingTokensInputChange = viewModel::onLocalMaxThinkingTokensInputChange,
                onSelectMaxThinkingTokensPreset = viewModel::selectLocalMaxThinkingTokensPreset,
                onTestClick = viewModel::testSelectedLocalModel,
                onCancelTestClick = viewModel::cancelLocalModelTest,
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { catalogExpanded = !catalogExpanded }
                            .padding(dimensionResource(id = R.dimen.padding_m)),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(id = R.string.vlm_settings_catalog_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text =
                                stringResource(
                                    id = R.string.vlm_settings_catalog_summary,
                                    installedCatalogCount,
                                    preselectedModels.size,
                                ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector =
                            if (catalogExpanded) {
                                Icons.Default.ExpandLess
                            } else {
                                Icons.Default.ExpandMore
                            },
                        contentDescription = null,
                    )
                }
            }

            if (catalogExpanded) {
                preselectedModels.forEach { spec ->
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
                        onLicenseClick = {
                            if (spec.licenseUrl.isNotBlank()) {
                                spec.licenseUrl.toUri().openInBrowser(context)
                            }
                        },
                    )
                }
            }
        }
    }

    if (uiState.customModelDialog.isVisible) {
        AddCustomVlmModelDialog(
            state = uiState.customModelDialog,
            onDismiss = viewModel::dismissAddCustomModelDialog,
            onSourceTypeChange = viewModel::onCustomModelSourceTypeChange,
            onDisplayNameChange = viewModel::onCustomModelDisplayNameChange,
            onModelUrlChange = viewModel::onCustomModelUrlChange,
            onMmprojUrlChange = viewModel::onCustomMmprojUrlChange,
            onModelSha256Change = viewModel::onCustomModelSha256Change,
            onMmprojSha256Change = viewModel::onCustomMmprojSha256Change,
            onModelFilePicked = viewModel::onCustomModelFilePicked,
            onMmprojFilePicked = viewModel::onCustomMmprojFilePicked,
            onMaxImageDimensionChange = viewModel::onCustomMaxImageDimensionChange,
            onDisableThinkingPrefixChange = viewModel::onCustomDisableThinkingPrefixChange,
            onConfirm = viewModel::submitCustomModel,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VlmModelSelectorCombobox(
    models: List<VlmModelSpec>,
    selectedModel: VlmModelSpec,
    modelStates: Map<String, VlmModelDownloadState>,
    onSelectModel: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = selectedModel.displayName,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(text = stringResource(id = R.string.vlm_settings_model_combobox_label)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
            modifier =
                Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            models.forEach { spec ->
                val state = modelStates[spec.id] ?: VlmModelDownloadState.NotInstalled
                val statusLabel = modelStateSummaryLabel(spec = spec, state = state)
                DropdownMenuItem(
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = spec.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (spec.id == selectedModel.id) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color =
                                    if (state is VlmModelDownloadState.Installed) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    trailingIcon = {
                        if (spec.id == selectedModel.id) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    onClick = {
                        onSelectModel(spec.id)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun modelStateSummaryLabel(
    spec: VlmModelSpec,
    state: VlmModelDownloadState,
): String {
    val prefix =
        when {
            spec.isCustom -> stringResource(id = R.string.vlm_custom_badge) + " · "
            spec.isRecommended -> stringResource(id = R.string.vlm_settings_recommended_badge) + " · "
            else -> ""
        }
    val status =
        when (state) {
            is VlmModelDownloadState.Installed -> {
                val gb = state.totalBytesOnDisk.toDouble() / BYTES_PER_GIB
                stringResource(id = R.string.vlm_settings_installed_size, gb)
            }

            is VlmModelDownloadState.Downloading -> {
                if (state.isIndeterminate) {
                    stringResource(
                        id = R.string.vlm_settings_status_downloading_indeterminate,
                        state.currentFileIndex,
                        state.totalFiles,
                        state.currentFileName,
                    )
                } else {
                    stringResource(
                        id = R.string.vlm_settings_status_downloading,
                        state.currentFileIndex,
                        state.totalFiles,
                        state.currentFileName,
                        (state.progress * 100f).toInt(),
                    )
                }
            }

            is VlmModelDownloadState.Importing -> {
                stringResource(
                    id = R.string.vlm_settings_status_importing_indeterminate,
                    state.currentFileIndex,
                    state.totalFiles,
                    state.currentFileName,
                )
            }

            is VlmModelDownloadState.Verifying ->
                stringResource(id = R.string.vlm_settings_status_verifying, state.currentFileName)

            is VlmModelDownloadState.Error -> state.message

            is VlmModelDownloadState.NotInstalled -> {
                if (spec.totalSizeBytes > 0L) {
                    val gb = spec.totalSizeBytes.toDouble() / BYTES_PER_GIB
                    stringResource(id = R.string.vlm_settings_download_size, gb)
                } else {
                    stringResource(id = R.string.vlm_settings_status_not_downloaded)
                }
            }
        }
    return prefix + status
}

@Composable
private fun AddCustomVlmModelDialog(
    state: CustomModelDialogState,
    onDismiss: () -> Unit,
    onSourceTypeChange: (CustomVlmSourceType) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onModelUrlChange: (String) -> Unit,
    onMmprojUrlChange: (String) -> Unit,
    onModelSha256Change: (String) -> Unit,
    onMmprojSha256Change: (String) -> Unit,
    onModelFilePicked: (Uri) -> Unit,
    onMmprojFilePicked: (Uri) -> Unit,
    onMaxImageDimensionChange: (String) -> Unit,
    onDisableThinkingPrefixChange: (String) -> Unit,
    onConfirm: () -> Unit,
) {
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    val modelFileLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(onModelFilePicked)
        }
    val mmprojFileLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(onMmprojFilePicked)
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(id = R.string.vlm_custom_dialog_title)) },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = state.sourceType == CustomVlmSourceType.URL,
                        onClick = { onSourceTypeChange(CustomVlmSourceType.URL) },
                        label = { Text(text = stringResource(id = R.string.vlm_custom_source_url)) },
                    )
                    FilterChip(
                        selected = state.sourceType == CustomVlmSourceType.LOCAL_FILE,
                        onClick = { onSourceTypeChange(CustomVlmSourceType.LOCAL_FILE) },
                        label = { Text(text = stringResource(id = R.string.vlm_custom_source_local)) },
                    )
                }

                DefaultOutlinedTextField(
                    value = state.displayName,
                    onValueChange = onDisplayNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = stringResource(id = R.string.vlm_custom_name_label)) },
                    placeholder = { Text(text = stringResource(id = R.string.vlm_custom_name_placeholder)) },
                    singleLine = true,
                )

                when (state.sourceType) {
                    CustomVlmSourceType.URL -> {
                        DefaultOutlinedTextField(
                            value = state.modelUrl,
                            onValueChange = onModelUrlChange,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(text = stringResource(id = R.string.vlm_custom_model_url_label)) },
                            placeholder = { Text(text = stringResource(id = R.string.vlm_custom_url_placeholder)) },
                            keyboardOptions =
                                KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Next,
                                ),
                            singleLine = true,
                        )
                        DefaultOutlinedTextField(
                            value = state.mmprojUrl,
                            onValueChange = onMmprojUrlChange,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(text = stringResource(id = R.string.vlm_custom_mmproj_url_label)) },
                            placeholder = { Text(text = stringResource(id = R.string.vlm_custom_url_placeholder)) },
                            keyboardOptions =
                                KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Done,
                                ),
                            singleLine = true,
                        )
                    }

                    CustomVlmSourceType.LOCAL_FILE -> {
                        OutlinedButton(
                            onClick = { modelFileLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text =
                                    state.modelFileName.ifBlank {
                                        stringResource(id = R.string.vlm_custom_pick_model_file)
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedButton(
                            onClick = { mmprojFileLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text =
                                    state.mmprojFileName.ifBlank {
                                        stringResource(id = R.string.vlm_custom_pick_mmproj_file)
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = stringResource(id = R.string.vlm_custom_local_copy_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                TextButton(
                    onClick = { showAdvanced = !showAdvanced },
                    modifier = Modifier.align(Alignment.Start),
                ) {
                    Text(text = stringResource(id = R.string.vlm_custom_advanced_options))
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector =
                            if (showAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                    )
                }

                if (showAdvanced) {
                    DefaultOutlinedTextField(
                        value = state.maxImageDimension,
                        onValueChange = onMaxImageDimensionChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(text = stringResource(id = R.string.vlm_custom_max_image_dim_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    DefaultOutlinedTextField(
                        value = state.disableThinkingPrefix,
                        onValueChange = onDisableThinkingPrefixChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(text = stringResource(id = R.string.vlm_custom_thinking_prefix_label)) },
                        placeholder = { Text(text = stringResource(id = R.string.vlm_custom_thinking_prefix_placeholder)) },
                        singleLine = true,
                    )
                    Text(
                        text = stringResource(id = R.string.vlm_custom_thinking_prefix_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.sourceType == CustomVlmSourceType.URL) {
                        DefaultOutlinedTextField(
                            value = state.modelSha256,
                            onValueChange = onModelSha256Change,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(text = stringResource(id = R.string.vlm_custom_model_sha256_label)) },
                            singleLine = true,
                        )
                        DefaultOutlinedTextField(
                            value = state.mmprojSha256,
                            onValueChange = onMmprojSha256Change,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(text = stringResource(id = R.string.vlm_custom_mmproj_sha256_label)) },
                            singleLine = true,
                        )
                    }
                }

                state.error?.let { error ->
                    Text(
                        text = error.asString(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(
                    text =
                        stringResource(
                            id =
                                if (state.sourceType == CustomVlmSourceType.URL) {
                                    R.string.vlm_custom_save_and_download
                                } else {
                                    R.string.vlm_custom_import_action
                                },
                        ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.recipe_scan_cancel))
            }
        },
    )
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
    maxOutputTokens: Int,
    maxOutputTokensInput: String,
    maxOutputTokensError: UiText?,
    maxThinkingTokensInput: String,
    maxThinkingTokensError: UiText?,
    testState: VlmConfigurationTestState,
    onThinkingEnabledChange: (Boolean) -> Unit,
    onThinkingEffortChange: (VlmThinkingEffort) -> Unit,
    onMaxOutputTokensInputChange: (String) -> Unit,
    onSelectMaxOutputTokensPreset: (Int) -> Unit,
    onMaxThinkingTokensInputChange: (String) -> Unit,
    onSelectMaxThinkingTokensPreset: (Int) -> Unit,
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
                if (thinkingConfig.enabled) {
                    TokenLimitSelector(
                        titleRes = R.string.vlm_settings_thinking_token_limit_title,
                        description =
                            stringResource(
                                id = R.string.vlm_settings_thinking_token_limit_description,
                                VlmLocalTokenLimits.MIN_THINKING_TOKENS,
                                VlmLocalTokenLimits.MAX_THINKING_TOKENS,
                            ),
                        presets = VlmLocalTokenLimits.THINKING_PRESETS,
                        selectedValue = thinkingConfig.maxThinkingTokens,
                        inputValue = maxThinkingTokensInput,
                        error = maxThinkingTokensError,
                        onSelectPreset = onSelectMaxThinkingTokensPreset,
                        onInputChange = onMaxThinkingTokensInputChange,
                    )
                }
            }
            TokenLimitSelector(
                titleRes = R.string.vlm_settings_output_token_limit_title,
                description =
                    stringResource(
                        id = R.string.vlm_settings_output_token_limit_description,
                        VlmLocalTokenLimits.MIN_OUTPUT_TOKENS,
                        VlmLocalTokenLimits.MAX_OUTPUT_TOKENS,
                    ),
                presets = VlmLocalTokenLimits.OUTPUT_PRESETS,
                selectedValue = maxOutputTokens,
                inputValue = maxOutputTokensInput,
                error = maxOutputTokensError,
                onSelectPreset = onSelectMaxOutputTokensPreset,
                onInputChange = onMaxOutputTokensInputChange,
            )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TokenLimitSelector(
    @StringRes titleRes: Int,
    description: String,
    presets: List<Int>,
    selectedValue: Int,
    inputValue: String,
    error: UiText?,
    onSelectPreset: (Int) -> Unit,
    onInputChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(id = titleRes),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            presets.forEach { preset ->
                FilterChip(
                    selected = error == null && selectedValue == preset,
                    onClick = { onSelectPreset(preset) },
                    label = { Text(text = preset.toString()) },
                )
            }
        }
        DefaultOutlinedTextField(
            value = inputValue,
            onValueChange = onInputChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(text = stringResource(id = R.string.vlm_settings_token_limit_input_label)) },
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
            singleLine = true,
        )
        error?.let { err ->
            Text(
                text = err.asString(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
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
                when {
                    spec.isCustom -> {
                        AssistChip(
                            onClick = {},
                            label = { Text(text = stringResource(id = R.string.vlm_custom_badge)) },
                        )
                    }

                    spec.isRecommended -> {
                        AssistChip(
                            onClick = {},
                            label = { Text(text = stringResource(id = R.string.vlm_settings_recommended_badge)) },
                        )
                    }
                }
            }

            val sizeGb = spec.totalSizeBytes.toDouble() / BYTES_PER_GIB
            val metaLine =
                if (spec.totalSizeBytes > 0L) {
                    stringResource(id = R.string.vlm_settings_download_size, sizeGb) + " · " +
                        stringResource(id = R.string.vlm_settings_ram_requirement, spec.recommendedMinRamGb)
                } else {
                    stringResource(id = R.string.vlm_custom_files_summary, spec.modelArtifact.fileName, spec.mmprojArtifact.fileName)
                }
            Text(
                text = metaLine,
                style = MaterialTheme.typography.bodySmall,
            )

            if (capability != null && !spec.isCustom && !capability.hasRecommendedRamFor(spec)) {
                Text(
                    text = stringResource(id = R.string.recipe_scan_low_ram_warning, spec.recommendedMinRamGb),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (capability != null &&
                spec.totalSizeBytes > 0L &&
                state !is VlmModelDownloadState.Installed &&
                !capability.hasSufficientStorageFor(spec)
            ) {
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
                        if (spec.isCustom) {
                            TextButton(onClick = onDeleteClick) {
                                Icon(imageVector = Icons.Default.Delete, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(text = stringResource(id = R.string.vlm_custom_action_remove))
                            }
                        } else if (spec.licenseUrl.isNotBlank()) {
                            TextButton(onClick = onLicenseClick) {
                                Text(text = stringResource(id = R.string.vlm_settings_license_label, spec.licenseName))
                            }
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }

                        if (spec.hasDownloadUrls) {
                            Button(onClick = onDownloadClick) {
                                Icon(imageVector = Icons.Default.Download, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = stringResource(id = R.string.vlm_settings_action_download))
                            }
                        }
                    }
                }

                is VlmModelDownloadState.Downloading -> {
                    Text(
                        text =
                            if (state.isIndeterminate) {
                                stringResource(
                                    id = R.string.vlm_settings_status_downloading_indeterminate,
                                    state.currentFileIndex,
                                    state.totalFiles,
                                    state.currentFileName,
                                )
                            } else {
                                stringResource(
                                    id = R.string.vlm_settings_status_downloading,
                                    state.currentFileIndex,
                                    state.totalFiles,
                                    state.currentFileName,
                                    (state.progress * 100f).toInt(),
                                )
                            },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (state.isIndeterminate) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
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

                is VlmModelDownloadState.Importing -> {
                    Text(
                        text =
                            if (state.isIndeterminate) {
                                stringResource(
                                    id = R.string.vlm_settings_status_importing_indeterminate,
                                    state.currentFileIndex,
                                    state.totalFiles,
                                    state.currentFileName,
                                )
                            } else {
                                stringResource(
                                    id = R.string.vlm_settings_status_importing,
                                    state.currentFileIndex,
                                    state.totalFiles,
                                    state.currentFileName,
                                    (state.progress * 100f).toInt(),
                                )
                            },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (state.isIndeterminate) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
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
                    val onDiskGb = state.totalBytesOnDisk.toDouble() / BYTES_PER_GIB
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
                            Text(
                                text =
                                    stringResource(
                                        id =
                                            if (spec.isCustom) {
                                                R.string.vlm_custom_action_remove
                                            } else {
                                                R.string.vlm_settings_action_delete
                                            },
                                    ),
                            )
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
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (spec.isCustom) {
                            TextButton(onClick = onDeleteClick) {
                                Icon(imageVector = Icons.Default.Delete, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(text = stringResource(id = R.string.vlm_custom_action_remove))
                            }
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }
                        if (spec.hasDownloadUrls) {
                            Button(onClick = onDownloadClick) {
                                Text(text = stringResource(id = R.string.error_retry))
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0
