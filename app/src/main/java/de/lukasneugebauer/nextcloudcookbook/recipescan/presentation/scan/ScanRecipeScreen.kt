package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.scan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.generated.destinations.RecipeCreateScreenDestination
import com.ramcosta.composedestinations.generated.destinations.ScanRecipeScreenDestination
import com.ramcosta.composedestinations.generated.destinations.VlmModelSettingsScreenDestination
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.presentation.MainGraph
import de.lukasneugebauer.nextcloudcookbook.core.presentation.components.HideBottomNavigation
import de.lukasneugebauer.nextcloudcookbook.core.util.openInBrowser
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSelection
import de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.components.RecipeCropOverlay
import de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.settings.DeviceReadinessCard
import de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.settings.VlmModelCard
import de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.settings.VlmModelSelectorCombobox
import java.io.File

@Destination<MainGraph>
@Composable
fun AnimatedVisibilityScope.ScanRecipeScreen(
    navigator: DestinationsNavigator,
    viewModel: ScanRecipeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val imageProcessingFailedMessage = stringResource(id = R.string.error_image_processing_failed)
    var pendingCameraUriString by rememberSaveable { mutableStateOf<String?>(null) }

    HideBottomNavigation()

    val handleSelectedUri: (Uri) -> Unit = { selectedUri ->
        viewModel.onImageSelected(uri = selectedUri)
    }

    val takePictureLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            if (success) {
                pendingCameraUriString?.toUri()?.let { uri ->
                    handleSelectedUri(uri)
                }
            }
        }

    val pickImageLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { handleSelectedUri(it) }
        }

    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            viewModel.startExtraction()
        }

    val startExtractionWithNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startExtraction()
        }
    }

    val launchCamera: () -> Unit = {
        runCatching { createScanPhotoUri(context) }
            .onSuccess { uri ->
                pendingCameraUriString = uri.toString()
                takePictureLauncher.launch(uri)
            }.onFailure {
                viewModel.onErrorMessage(imageProcessingFailedMessage)
            }
    }

    val launchGallery: () -> Unit = {
        pickImageLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    val extractedStep = uiState.step as? ScanRecipeStep.Extracted
    LaunchedEffect(extractedStep?.draftId, lifecycleOwner) {
        val draftId = extractedStep?.draftId ?: return@LaunchedEffect
        lifecycleOwner.withResumed {
            viewModel.onExtractedNavigated()
            navigator.navigate(RecipeCreateScreenDestination(draftId = draftId)) {
                popUpTo(ScanRecipeScreenDestination) { inclusive = true }
            }
        }
    }

    LaunchedEffect(uiState.step is ScanRecipeStep.Error, lifecycleOwner) {
        if (uiState.step !is ScanRecipeStep.Error) return@LaunchedEffect
        lifecycleOwner.withResumed {
            viewModel.dismissResultNotification()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.recipe_scan_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            navigator.navigateUp()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(id = R.string.common_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { navigator.navigate(VlmModelSettingsScreenDestination) },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = stringResource(id = R.string.recipe_scan_manage_models),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier =
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(dimensionResource(id = R.dimen.padding_m))

        when (val step = uiState.step) {
            is ScanRecipeStep.ModelRequired -> {
                ModelSetupContent(
                    uiState = uiState,
                    modifier = contentModifier,
                    onDownloadModel = viewModel::downloadModel,
                    onCancelDownload = viewModel::cancelDownload,
                    onSelectModel = viewModel::selectModel,
                    onUseOpenAi = viewModel::useOpenAiCompatible,
                    onOpenAiSettings = { navigator.navigate(VlmModelSettingsScreenDestination) },
                    onOpenLicense = { url -> url.toUri().openInBrowser(context) },
                )
            }

            is ScanRecipeStep.SelectImage -> {
                SelectImageContent(
                    activeModelName = uiState.activeSelection.displayName,
                    isLocalModel = uiState.activeSelection.isLocal,
                    capability = uiState.deviceCapability,
                    modifier = contentModifier,
                    onTakePhotoClick = launchCamera,
                    onPickGalleryClick = launchGallery,
                    onManageModelsClick = { navigator.navigate(VlmModelSettingsScreenDestination) },
                )
            }

            is ScanRecipeStep.CropImage -> {
                CropImageContent(
                    step = step,
                    isLocalModel = uiState.activeSelection.isLocal,
                    capability = uiState.deviceCapability,
                    modifier = contentModifier,
                    onCropRectChange = viewModel::updateCropRect,
                    onRotateClick = viewModel::rotateImageClockwise,
                    onResetCropClick = viewModel::resetCrop,
                    onExtractClick = startExtractionWithNotificationPermission,
                    onChangePhotoClick = viewModel::backToImageSelection,
                )
            }

            is ScanRecipeStep.Extracting -> {
                ExtractingContent(
                    progress = step.progress,
                    activeModelName = step.modelDisplayName ?: uiState.activeSelection.displayName,
                    modifier = contentModifier,
                    onCancelClick = viewModel::cancelExtraction,
                )
            }

            is ScanRecipeStep.Extracted -> {
                Box(modifier = contentModifier, contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            is ScanRecipeStep.Error -> {
                ErrorContent(
                    message = step.message,
                    hasImage = step.imageUri != null,
                    modifier = contentModifier,
                    onRetryClick = startExtractionWithNotificationPermission,
                    onBackToCropClick = viewModel::backToCropFromError,
                    onSelectAnotherPhotoClick = viewModel::backToImageSelection,
                )
            }
        }
    }
}

@Composable
private fun ModelSetupContent(
    uiState: ScanRecipeUiState,
    modifier: Modifier,
    onDownloadModel: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onUseOpenAi: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenLicense: (String) -> Unit,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(id = R.dimen.padding_m)),
    ) {
        Text(
            text = stringResource(id = R.string.recipe_scan_model_required_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = stringResource(id = R.string.recipe_scan_model_required_body),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(id = R.string.vlm_settings_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (uiState.isSavedOpenAiConfigured) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(dimensionResource(id = R.dimen.padding_m)),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.vlm_settings_openai_section),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text =
                            stringResource(
                                id = R.string.recipe_scan_openai_configured,
                                uiState.savedOpenAiModelId,
                            ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(onClick = onUseOpenAi) {
                            Text(text = stringResource(id = R.string.vlm_settings_openai_use_saved))
                        }
                    }
                }
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(dimensionResource(id = R.dimen.padding_m)),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.recipe_scan_model_required_openai_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(id = R.string.recipe_scan_model_required_openai_body),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        OutlinedButton(onClick = onOpenAiSettings) {
                            Text(text = stringResource(id = R.string.recipe_scan_model_required_openai_button))
                        }
                    }
                }
            }
        }

        uiState.deviceCapability?.let { capability ->
            DeviceReadinessCard(capability = capability)
        }

        val selectedLocalSpec =
            (uiState.activeSelection as? VlmModelSelection.Local)?.spec
                ?: uiState.models.firstOrNull()
                ?: VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0
        val selectedState = uiState.modelStates[selectedLocalSpec.id] ?: VlmModelDownloadState.NotInstalled

        VlmModelSelectorCombobox(
            models = uiState.models,
            selectedModel = selectedLocalSpec,
            modelStates = uiState.modelStates,
            onSelectModel = onSelectModel,
        )

        VlmModelCard(
            spec = selectedLocalSpec,
            state = selectedState,
            isSelected =
                uiState.activeSelection
                    .let { it is VlmModelSelection.Local && it.spec.id == selectedLocalSpec.id },
            capability = uiState.deviceCapability,
            onDownloadClick = { onDownloadModel(selectedLocalSpec.id) },
            onCancelClick = { onCancelDownload(selectedLocalSpec.id) },
            onSelectClick = { onSelectModel(selectedLocalSpec.id) },
            onDeleteClick = {},
            onLicenseClick = {
                if (selectedLocalSpec.licenseUrl.isNotBlank()) {
                    onOpenLicense(selectedLocalSpec.licenseUrl)
                }
            },
        )
    }
}

@Composable
private fun SelectImageContent(
    activeModelName: String,
    isLocalModel: Boolean,
    capability: DeviceCapabilityInfo?,
    modifier: Modifier,
    onTakePhotoClick: () -> Unit,
    onPickGalleryClick: () -> Unit,
    onManageModelsClick: () -> Unit,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(id = R.dimen.padding_m)),
    ) {
        if (isLocalModel && capability != null && !capability.isNativeLibraryAvailable) {
            NativeRuntimeMissingBanner()
        }

        Text(
            text = stringResource(id = R.string.recipe_scan_select_image_hint),
            style = MaterialTheme.typography.bodyLarge,
        )

        Button(
            onClick = onTakePhotoClick,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(imageVector = Icons.Default.PhotoCamera, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(id = R.string.recipe_scan_take_photo))
        }

        OutlinedButton(
            onClick = onPickGalleryClick,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(imageVector = Icons.Default.PhotoLibrary, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(id = R.string.recipe_scan_choose_gallery))
        }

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
                        .padding(dimensionResource(id = R.dimen.padding_m)),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text =
                            stringResource(
                                id =
                                    if (isLocalModel) {
                                        R.string.recipe_scan_active_model
                                    } else {
                                        R.string.recipe_scan_active_model_remote
                                    },
                                activeModelName,
                            ),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        text =
                            stringResource(
                                id =
                                    if (isLocalModel) {
                                        R.string.recipe_scan_privacy_note
                                    } else {
                                        R.string.recipe_scan_privacy_note_remote
                                    },
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onManageModelsClick) {
                    Text(text = stringResource(id = R.string.recipe_scan_manage_models))
                }
            }
        }
    }
}

@Composable
private fun CropImageContent(
    step: ScanRecipeStep.CropImage,
    isLocalModel: Boolean,
    capability: DeviceCapabilityInfo?,
    modifier: Modifier,
    onCropRectChange: (de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect) -> Unit,
    onRotateClick: () -> Unit,
    onResetCropClick: () -> Unit,
    onExtractClick: () -> Unit,
    onChangePhotoClick: () -> Unit,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(id = R.dimen.padding_m)),
    ) {
        if (isLocalModel && capability != null && !capability.isNativeLibraryAvailable) {
            NativeRuntimeMissingBanner()
        }

        Text(
            text = stringResource(id = R.string.recipe_scan_crop_hint),
            style = MaterialTheme.typography.bodyMedium,
        )

        when {
            step.isLoadingPreview -> {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(240.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            step.previewBitmap != null -> {
                RecipeCropOverlay(
                    bitmap = step.previewBitmap,
                    cropRect = step.cropRect,
                    onCropRectChange = onCropRectChange,
                )
            }

            else -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(dimensionResource(id = R.dimen.padding_m)),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.error_image_processing_failed),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        if (!step.previewError.isNullOrBlank()) {
                            Text(
                                text = step.previewError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
            }
        }

        val isReadyForActions = !step.isLoadingPreview && step.previewBitmap != null && step.previewError == null

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onRotateClick,
                enabled = isReadyForActions,
                modifier = Modifier.weight(1f),
            ) {
                Icon(imageVector = Icons.Default.RotateRight, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(id = R.string.recipe_scan_rotate))
            }
            OutlinedButton(
                onClick = onResetCropClick,
                enabled = isReadyForActions,
                modifier = Modifier.weight(1f),
            ) {
                Icon(imageVector = Icons.Default.CropFree, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(id = R.string.recipe_scan_reset_crop))
            }
        }

        Button(
            onClick = onExtractClick,
            enabled = isReadyForActions,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(imageVector = Icons.Default.AutoAwesome, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(id = R.string.recipe_scan_extract_button))
        }

        TextButton(
            onClick = onChangePhotoClick,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text(text = stringResource(id = R.string.recipe_scan_change_photo))
        }
    }
}

@Composable
private fun ExtractingContent(
    progress: VlmInferenceProgress,
    activeModelName: String,
    modifier: Modifier,
    onCancelClick: () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = activeModelName,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.height(12.dp))

        val statusText =
            when (progress) {
                is VlmInferenceProgress.PreparingImage ->
                    stringResource(id = R.string.recipe_scan_stage_preparing)

                is VlmInferenceProgress.LoadingModel ->
                    stringResource(
                        id = R.string.recipe_scan_stage_loading_model,
                        (progress.progress * 100f).toInt().coerceIn(0, 100),
                    )

                is VlmInferenceProgress.EncodingImage ->
                    stringResource(id = R.string.recipe_scan_stage_encoding_image)

                is VlmInferenceProgress.RequestingRemote ->
                    stringResource(id = R.string.recipe_scan_stage_requesting_remote)

                is VlmInferenceProgress.Thinking ->
                    stringResource(id = R.string.recipe_scan_stage_thinking, progress.tokensGenerated)

                is VlmInferenceProgress.Generating ->
                    stringResource(id = R.string.recipe_scan_stage_generating, progress.tokensGenerated)

                is VlmInferenceProgress.ParsingResult ->
                    stringResource(id = R.string.recipe_scan_stage_parsing)
            }

        Text(
            text = statusText,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.height(16.dp))

        when (progress) {
            is VlmInferenceProgress.LoadingModel -> {
                LinearProgressIndicator(
                    progress = { progress.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            else -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        val partialPreview =
            when (progress) {
                is VlmInferenceProgress.Thinking -> progress.partialPreview
                is VlmInferenceProgress.Generating -> progress.partialPreview
                else -> ""
            }
        if (partialPreview.isNotBlank()) {
            Spacer(modifier = Modifier.height(16.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
            ) {
                Text(
                    text = partialPreview,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 6,
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        OutlinedButton(onClick = onCancelClick) {
            Text(text = stringResource(id = R.string.recipe_scan_cancel))
        }
    }
}

@Composable
private fun ErrorContent(
    message: String,
    hasImage: Boolean,
    modifier: Modifier,
    onRetryClick: () -> Unit,
    onBackToCropClick: () -> Unit,
    onSelectAnotherPhotoClick: () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Default.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(id = R.string.recipe_scan_error_title),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(20.dp))

        if (hasImage) {
            Button(
                onClick = onRetryClick,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(id = R.string.error_retry))
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onBackToCropClick,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(id = R.string.common_back))
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        TextButton(onClick = onSelectAnotherPhotoClick) {
            Text(text = stringResource(id = R.string.recipe_scan_change_photo))
        }
    }
}

@Composable
private fun NativeRuntimeMissingBanner() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
            ),
    ) {
        Row(
            modifier = Modifier.padding(dimensionResource(id = R.dimen.padding_m)),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(id = R.string.recipe_scan_native_missing_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = stringResource(id = R.string.recipe_scan_native_missing_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

private fun createScanPhotoUri(context: Context): Uri {
    val imagesDir =
        File(context.cacheDir, "recipe_images").apply {
            mkdirs()
        }
    val imageFile = File.createTempFile("recipe-scan-", ".jpg", imagesDir)
    return FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        imageFile,
    )
}
