package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.settings

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.presentation.MainGraph
import de.lukasneugebauer.nextcloudcookbook.core.presentation.components.HideBottomNavigation
import de.lukasneugebauer.nextcloudcookbook.core.util.openInBrowser
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec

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
                text = stringResource(id = R.string.recipe_scan_privacy_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            uiState.deviceCapability?.let { capability ->
                DeviceReadinessCard(capability = capability)
            }

            Text(
                text = stringResource(id = R.string.vlm_settings_models_section),
                style = MaterialTheme.typography.titleMedium,
            )

            uiState.models.forEach { spec ->
                val state = uiState.modelStates[spec.id] ?: VlmModelDownloadState.NotInstalled
                VlmModelCard(
                    spec = spec,
                    state = state,
                    isSelected = uiState.selectedModelId == spec.id,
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
