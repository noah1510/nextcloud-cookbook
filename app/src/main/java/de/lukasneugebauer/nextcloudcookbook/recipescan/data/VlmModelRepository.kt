package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import de.lukasneugebauer.nextcloudcookbook.core.data.PreferencesManager
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.jni.LlamaMtmdBridge
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmModelHelper
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmModelRecord
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CustomVlmSourceType
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.InstalledModelPaths
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmLocalTokenLimits
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelArtifact
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelDownloadState
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmThinkingEffort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Manages optional on-device VLM GGUF + mmproj model files in app-private storage,
 * including both preselected catalog models and user-added custom models (via URL or SAF import).
 * Supports resumable streaming downloads via OkHttp, optional SHA-256 verification,
 * GGUF header checks, cancellation, disk/RAM checks, and deletion.
 */
@Singleton
class VlmModelRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val okHttpClient: OkHttpClient,
        private val preferencesManager: PreferencesManager,
        private val applicationScope: CoroutineScope,
    ) {
        private val modelsRootDir: File
            get() = File(context.filesDir, MODELS_DIR_NAME).apply { mkdirs() }

        private val downloadClient: OkHttpClient by lazy {
            okHttpClient
                .newBuilder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        private val customRecordsState = MutableStateFlow<List<CustomVlmModelRecord>>(emptyList())
        private val _modelStates = MutableStateFlow<Map<String, VlmModelDownloadState>>(emptyMap())
        val modelStates: StateFlow<Map<String, VlmModelDownloadState>> = _modelStates.asStateFlow()

        private val activeJobs = mutableMapOf<String, Job>()

        val allModelsFlow: Flow<List<VlmModelSpec>> =
            preferencesManager.preferencesFlow.map { preferences ->
                val customSpecs = CustomVlmModelHelper.decodeRecords(preferences.customVlmModelsJson).map { it.toModelSpec() }
                VlmModelCatalog.allModels + customSpecs
            }

        val selectedModelIdFlow: Flow<String> =
            preferencesManager.preferencesFlow.map { preferences ->
                val customSpecs = CustomVlmModelHelper.decodeRecords(preferences.customVlmModelsJson).map { it.toModelSpec() }
                VlmModelCatalog.findById(preferences.selectedVlmModelId, customSpecs).id
            }

        val localThinkingConfigFlow: Flow<VlmThinkingConfig> =
            preferencesManager.preferencesFlow.map { preferences ->
                VlmThinkingConfig(
                    enabled = preferences.localVlmThinkingEnabled,
                    effort = VlmThinkingEffort.fromStorageValue(preferences.localVlmThinkingEffort),
                    maxThinkingTokens = VlmLocalTokenLimits.clampThinkingTokens(preferences.localVlmMaxThinkingTokens),
                )
            }

        val localMaxOutputTokensFlow: Flow<Int> =
            preferencesManager.preferencesFlow.map { preferences ->
                VlmLocalTokenLimits.clampOutputTokens(preferences.localVlmMaxOutputTokens)
            }

        val useOpenAiCompatibleFlow: Flow<Boolean> =
            preferencesManager.preferencesFlow.map { it.useOpenAiCompatible }

        val openAiConfigFlow: Flow<OpenAiCompatibleConfig> =
            preferencesManager.preferencesFlow.map { preferences ->
                OpenAiCompatibleConfig(
                    baseUrl = preferences.openAiBaseUrl,
                    apiKey = preferences.openAiApiKey,
                    modelId = preferences.openAiModelId,
                    thinkingEnabled = preferences.openAiThinkingEnabled,
                    thinkingEffort = VlmThinkingEffort.fromStorageValue(preferences.openAiThinkingEffort),
                )
            }

        init {
            preferencesManager.preferencesFlow
                .map { CustomVlmModelHelper.decodeRecords(it.customVlmModelsJson) }
                .onEach { records ->
                    customRecordsState.value = records
                    refreshInstalledStates()
                }.launchIn(applicationScope)
            refreshInstalledStates()
            pruneRetiredModels()
        }

        private fun currentCustomSpecs(): List<VlmModelSpec> = customRecordsState.value.map { it.toModelSpec() }

        private fun currentAllModels(): List<VlmModelSpec> = VlmModelCatalog.allModels + currentCustomSpecs()

        fun findModelById(modelId: String?): VlmModelSpec = VlmModelCatalog.findById(modelId, currentCustomSpecs())

        private fun pruneRetiredModels() {
            applicationScope.launch(Dispatchers.IO) {
                VlmModelCatalog.retiredModelIds.forEach { retiredId ->
                    val dir = File(modelsRootDir, retiredId)
                    if (dir.exists()) {
                        runCatching { dir.deleteRecursively() }
                            .onFailure { Timber.w(it, "Failed to delete retired VLM model directory $retiredId") }
                    }
                }
            }
        }

        fun refreshInstalledStates() {
            val current = _modelStates.value
            val refreshed =
                currentAllModels().associate { spec ->
                    val existingState = current[spec.id]
                    val state =
                        when (existingState) {
                            is VlmModelDownloadState.Downloading,
                            is VlmModelDownloadState.Importing,
                            is VlmModelDownloadState.Verifying,
                            -> existingState
                            else -> inspectModelOnDisk(spec)
                        }
                    spec.id to state
                }
            _modelStates.value = refreshed
        }

        fun getDeviceCapabilityInfo(): DeviceCapabilityInfo {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            activityManager?.getMemoryInfo(memInfo)

            val statFs = StatFs(modelsRootDir.absolutePath)
            val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()

            return DeviceCapabilityInfo(
                totalRamBytes = memInfo.totalMem,
                availableRamBytes = memInfo.availMem,
                availableStorageBytes = statFs.availableBytes,
                supportedAbis = abis,
                isArm64Supported = abis.any { it.equals("arm64-v8a", ignoreCase = true) },
                isNativeLibraryAvailable = LlamaMtmdBridge.isNativeLibraryAvailable(),
            )
        }

        fun getInstalledModelPaths(modelId: String): InstalledModelPaths? {
            val spec = findModelById(modelId)
            val modelFile = artifactFile(spec, spec.modelArtifact)
            val mmprojFile = artifactFile(spec, spec.mmprojArtifact)
            return if (modelFile.isFile && modelFile.length() > 0L && mmprojFile.isFile && mmprojFile.length() > 0L) {
                InstalledModelPaths(
                    modelSpec = spec,
                    modelPath = modelFile.absolutePath,
                    mmprojPath = mmprojFile.absolutePath,
                )
            } else {
                null
            }
        }

        fun getAnyInstalledModel(): InstalledModelPaths? = currentAllModels().firstNotNullOfOrNull { getInstalledModelPaths(it.id) }

        suspend fun selectModel(modelId: String) {
            val resolved = findModelById(modelId)
            preferencesManager.updateSelectedVlmModelId(resolved.id)
            preferencesManager.updateUseOpenAiCompatible(false)
        }

        suspend fun setLocalThinkingEnabled(enabled: Boolean) {
            preferencesManager.updateLocalVlmThinkingEnabled(enabled)
        }

        suspend fun setLocalThinkingEffort(effort: VlmThinkingEffort) {
            preferencesManager.updateLocalVlmThinkingEffort(effort.apiValue)
        }

        suspend fun setLocalMaxOutputTokens(maxTokens: Int) {
            preferencesManager.updateLocalVlmMaxOutputTokens(VlmLocalTokenLimits.clampOutputTokens(maxTokens))
        }

        suspend fun setLocalMaxThinkingTokens(maxTokens: Int) {
            preferencesManager.updateLocalVlmMaxThinkingTokens(VlmLocalTokenLimits.clampThinkingTokens(maxTokens))
        }

        suspend fun getOpenAiConfig(): OpenAiCompatibleConfig {
            val preferences = preferencesManager.preferencesFlow.first()
            return OpenAiCompatibleConfig(
                baseUrl = preferences.openAiBaseUrl,
                apiKey = preferences.openAiApiKey,
                modelId = preferences.openAiModelId,
                thinkingEnabled = preferences.openAiThinkingEnabled,
                thinkingEffort = VlmThinkingEffort.fromStorageValue(preferences.openAiThinkingEffort),
            )
        }

        suspend fun saveOpenAiCompatibleSettings(
            baseUrl: String,
            apiKey: String,
            modelId: String,
            thinkingEnabled: Boolean,
            thinkingEffort: VlmThinkingEffort,
        ) {
            preferencesManager.updateOpenAiCompatibleSettings(
                baseUrl = baseUrl.trim(),
                apiKey = apiKey.trim(),
                modelId = modelId.trim(),
                thinkingEnabled = thinkingEnabled,
                thinkingEffort = thinkingEffort.apiValue,
            )
        }

        suspend fun activateOpenAiCompatible() {
            preferencesManager.updateUseOpenAiCompatible(true)
        }

        suspend fun addCustomUrlModel(
            displayName: String,
            modelUrl: String,
            mmprojUrl: String,
            modelSha256: String = "",
            mmprojSha256: String = "",
            maxImageDimension: Int = CustomVlmModelRecord.DEFAULT_MAX_IMAGE_DIMENSION,
            disableThinkingPrefix: String = "",
            startDownloadImmediately: Boolean = true,
        ): VlmModelSpec {
            val existingRecords = readStoredCustomRecords()
            val existingIds = currentAllModels().map { it.id }.toSet() + existingRecords.map { it.id }.toSet()
            val id = CustomVlmModelHelper.generateCustomId(displayName, existingIds)
            val (modelFileName, mmprojFileName) =
                CustomVlmModelHelper.ensureDistinctArtifactNames(
                    modelFileName = CustomVlmModelHelper.deriveFileNameFromUrl(modelUrl, "model.gguf"),
                    mmprojFileName = CustomVlmModelHelper.deriveFileNameFromUrl(mmprojUrl, "mmproj.gguf"),
                )
            val record =
                CustomVlmModelRecord(
                    id = id,
                    displayName = displayName.trim(),
                    modelFileName = modelFileName,
                    modelDownloadUrl = modelUrl.trim(),
                    modelSha256 = modelSha256.trim().lowercase(),
                    mmprojFileName = mmprojFileName,
                    mmprojDownloadUrl = mmprojUrl.trim(),
                    mmprojSha256 = mmprojSha256.trim().lowercase(),
                    maxImageDimension =
                        maxImageDimension.coerceIn(
                            CustomVlmModelRecord.MIN_IMAGE_DIMENSION,
                            CustomVlmModelRecord.MAX_IMAGE_DIMENSION,
                        ),
                    disableThinkingPrefix = disableThinkingPrefix,
                    sourceType = CustomVlmSourceType.URL,
                )

            val updated = existingRecords + record
            customRecordsState.value = updated
            preferencesManager.updateCustomVlmModelsJson(CustomVlmModelHelper.encodeRecords(updated))
            preferencesManager.updateSelectedVlmModelId(record.id)
            preferencesManager.updateUseOpenAiCompatible(false)
            refreshInstalledStates()

            val spec = record.toModelSpec()
            if (startDownloadImmediately) {
                startDownload(spec.id)
            }
            return spec
        }

        suspend fun importCustomLocalModel(
            displayName: String,
            modelUri: Uri,
            mmprojUri: Uri,
            modelFileDisplayName: String? = null,
            mmprojFileDisplayName: String? = null,
            maxImageDimension: Int = CustomVlmModelRecord.DEFAULT_MAX_IMAGE_DIMENSION,
            disableThinkingPrefix: String = "",
        ): VlmModelSpec {
            val existingRecords = readStoredCustomRecords()
            val existingIds = currentAllModels().map { it.id }.toSet() + existingRecords.map { it.id }.toSet()
            val id = CustomVlmModelHelper.generateCustomId(displayName, existingIds)
            val resolvedModelName = modelFileDisplayName ?: queryUriDisplayName(modelUri)
            val resolvedMmprojName = mmprojFileDisplayName ?: queryUriDisplayName(mmprojUri)
            val (modelFileName, mmprojFileName) =
                CustomVlmModelHelper.ensureDistinctArtifactNames(
                    modelFileName = resolvedModelName ?: "model.gguf",
                    mmprojFileName = resolvedMmprojName ?: "mmproj.gguf",
                )
            val record =
                CustomVlmModelRecord(
                    id = id,
                    displayName = displayName.trim(),
                    modelFileName = modelFileName,
                    mmprojFileName = mmprojFileName,
                    maxImageDimension =
                        maxImageDimension.coerceIn(
                            CustomVlmModelRecord.MIN_IMAGE_DIMENSION,
                            CustomVlmModelRecord.MAX_IMAGE_DIMENSION,
                        ),
                    disableThinkingPrefix = disableThinkingPrefix,
                    sourceType = CustomVlmSourceType.LOCAL_FILE,
                )

            val updated = existingRecords + record
            customRecordsState.value = updated
            preferencesManager.updateCustomVlmModelsJson(CustomVlmModelHelper.encodeRecords(updated))
            preferencesManager.updateSelectedVlmModelId(record.id)
            preferencesManager.updateUseOpenAiCompatible(false)

            val spec = record.toModelSpec()
            startLocalImport(spec = spec, modelUri = modelUri, mmprojUri = mmprojUri)
            return spec
        }

        fun resolveDisplayName(uri: Uri): String? = queryUriDisplayName(uri)

        private fun startLocalImport(
            spec: VlmModelSpec,
            modelUri: Uri,
            mmprojUri: Uri,
        ) {
            if (activeJobs[spec.id]?.isActive == true) return

            val job =
                applicationScope.launch(Dispatchers.IO) {
                    try {
                        val modelSize = queryUriSize(modelUri)
                        val mmprojSize = queryUriSize(mmprojUri)
                        val knownTotalBytes =
                            if (modelSize > 0L && mmprojSize > 0L) {
                                modelSize + mmprojSize
                            } else {
                                0L
                            }
                        val capability = getDeviceCapabilityInfo()
                        val requiredSpace =
                            if (knownTotalBytes > 0L) {
                                knownTotalBytes + MIN_FREE_SPACE_BUFFER_BYTES
                            } else {
                                MIN_FREE_SPACE_BUFFER_BYTES
                            }
                        if (capability.availableStorageBytes < requiredSpace) {
                            updateModelState(
                                spec.id,
                                VlmModelDownloadState.Error(
                                    modelId = spec.id,
                                    message =
                                        "Insufficient free storage. Need at least " +
                                            "${formatGigabytes(requiredSpace)} GB free.",
                                ),
                            )
                            return@launch
                        }

                        val modelDir = modelDir(spec).apply { mkdirs() }
                        val pairs =
                            listOf(
                                spec.modelArtifact to modelUri,
                                spec.mmprojArtifact to mmprojUri,
                            )
                        var completedBytes = 0L
                        pairs.forEachIndexed { index, (artifact, sourceUri) ->
                            coroutineContext.ensureActive()
                            val targetFile = File(modelDir, artifact.fileName)
                            val copiedBytes =
                                copyUriToGgufFile(
                                    spec = spec,
                                    sourceUri = sourceUri,
                                    artifact = artifact,
                                    targetFile = targetFile,
                                    fileIndex = index + 1,
                                    totalFiles = pairs.size,
                                    baseBytesCopied = completedBytes,
                                    knownTotalBytes = knownTotalBytes,
                                )
                            completedBytes += copiedBytes
                        }

                        preferencesManager.updateSelectedVlmModelId(spec.id)
                        updateModelState(spec.id, inspectModelOnDisk(spec))
                    } catch (e: CancellationException) {
                        runCatching { modelDir(spec).deleteRecursively() }
                        updateModelState(spec.id, inspectModelOnDisk(spec))
                        throw e
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to import local VLM model ${spec.id}")
                        runCatching { modelDir(spec).deleteRecursively() }
                        updateModelState(
                            spec.id,
                            VlmModelDownloadState.Error(
                                modelId = spec.id,
                                message = e.message ?: "Model import failed.",
                            ),
                        )
                    } finally {
                        activeJobs.remove(spec.id)
                    }
                }
            activeJobs[spec.id] = job
        }

        private suspend fun copyUriToGgufFile(
            spec: VlmModelSpec,
            sourceUri: Uri,
            artifact: VlmModelArtifact,
            targetFile: File,
            fileIndex: Int,
            totalFiles: Int,
            baseBytesCopied: Long,
            knownTotalBytes: Long,
        ): Long {
            val partFile = File(targetFile.parentFile, "${artifact.fileName}.part")
            if (partFile.exists()) {
                partFile.delete()
            }
            val inputStream =
                context.contentResolver.openInputStream(sourceUri)
                    ?: throw IOException("Could not open selected file ${artifact.fileName}.")

            var copiedForFile = 0L
            var lastReportedAt = 0L
            val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)

            updateModelState(
                spec.id,
                VlmModelDownloadState.Importing(
                    modelId = spec.id,
                    bytesCopied = baseBytesCopied,
                    totalBytes = knownTotalBytes,
                    currentFileName = artifact.fileName,
                    currentFileIndex = fileIndex,
                    totalFiles = totalFiles,
                ),
            )

            try {
                FileOutputStream(partFile).use { output ->
                    inputStream.use { input ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            copiedForFile += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportedAt >= PROGRESS_UPDATE_INTERVAL_MS) {
                                lastReportedAt = now
                                updateModelState(
                                    spec.id,
                                    VlmModelDownloadState.Importing(
                                        modelId = spec.id,
                                        bytesCopied = baseBytesCopied + copiedForFile,
                                        totalBytes = knownTotalBytes,
                                        currentFileName = artifact.fileName,
                                        currentFileIndex = fileIndex,
                                        totalFiles = totalFiles,
                                    ),
                                )
                            }
                        }
                    }
                }

                verifyGgufMagicHeader(partFile, artifact.fileName)

                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!partFile.renameTo(targetFile)) {
                    throw IOException("Could not finalize imported file ${artifact.fileName}.")
                }
                return copiedForFile
            } catch (e: Exception) {
                partFile.delete()
                throw e
            }
        }

        fun startDownload(modelId: String) {
            val spec = findModelById(modelId)
            if (!spec.hasDownloadUrls) {
                updateModelState(
                    spec.id,
                    VlmModelDownloadState.Error(
                        modelId = spec.id,
                        message = "This custom model was imported from local files and has no download URLs.",
                    ),
                )
                return
            }
            if (activeJobs[spec.id]?.isActive == true) return

            val job =
                applicationScope.launch(Dispatchers.IO) {
                    try {
                        val capability = getDeviceCapabilityInfo()
                        val remainingBytesNeeded = calculateRemainingBytesNeeded(spec)
                        val requiredSpace = remainingBytesNeeded + MIN_FREE_SPACE_BUFFER_BYTES
                        if (capability.availableStorageBytes < requiredSpace) {
                            updateModelState(
                                spec.id,
                                VlmModelDownloadState.Error(
                                    modelId = spec.id,
                                    message =
                                        "Insufficient free storage. Need at least " +
                                            "${formatGigabytes(requiredSpace)} GB free.",
                                ),
                            )
                            return@launch
                        }

                        val modelDir = modelDir(spec).apply { mkdirs() }
                        val artifacts = spec.artifacts
                        var completedArtifactsBytes = 0L

                        artifacts.forEachIndexed { index, artifact ->
                            coroutineContext.ensureActive()
                            val targetFile = File(modelDir, artifact.fileName)
                            val alreadyComplete =
                                targetFile.isFile &&
                                    if (artifact.sizeBytes > 0L) {
                                        targetFile.length() == artifact.sizeBytes
                                    } else {
                                        targetFile.length() > 0L
                                    }
                            if (alreadyComplete) {
                                completedArtifactsBytes += targetFile.length()
                                return@forEachIndexed
                            }

                            val downloadedBytes =
                                downloadAndVerifyArtifact(
                                    spec = spec,
                                    artifact = artifact,
                                    targetFile = targetFile,
                                    fileIndex = index + 1,
                                    totalFiles = artifacts.size,
                                    baseBytesCompleted = completedArtifactsBytes,
                                )
                            completedArtifactsBytes += downloadedBytes
                        }

                        preferencesManager.updateSelectedVlmModelId(spec.id)
                        updateModelState(spec.id, inspectModelOnDisk(spec))
                    } catch (e: CancellationException) {
                        updateModelState(spec.id, inspectModelOnDisk(spec))
                        throw e
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to download VLM model ${spec.id}")
                        updateModelState(
                            spec.id,
                            VlmModelDownloadState.Error(
                                modelId = spec.id,
                                message = e.message ?: "Model download failed.",
                            ),
                        )
                    } finally {
                        activeJobs.remove(spec.id)
                    }
                }
            activeJobs[spec.id] = job
        }

        fun cancelDownload(modelId: String) {
            activeJobs.remove(modelId)?.cancel()
            val spec = findModelById(modelId)
            updateModelState(spec.id, inspectModelOnDisk(spec))
        }

        suspend fun deleteModel(modelId: String) =
            withContext(Dispatchers.IO) {
                activeJobs.remove(modelId)?.cancel()
                val spec = findModelById(modelId)
                val dir = modelDir(spec)
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
                if (spec.isCustom) {
                    val remainingRecords = readStoredCustomRecords().filterNot { it.id == spec.id }
                    customRecordsState.value = remainingRecords
                    preferencesManager.updateCustomVlmModelsJson(CustomVlmModelHelper.encodeRecords(remainingRecords))
                    _modelStates.update { current -> current - spec.id }
                    val currentSelectedId = preferencesManager.preferencesFlow.first().selectedVlmModelId
                    if (currentSelectedId == spec.id) {
                        val fallbackId = getAnyInstalledModel()?.modelSpec?.id ?: VlmModelCatalog.DEFAULT_MODEL_ID
                        preferencesManager.updateSelectedVlmModelId(fallbackId)
                    }
                } else {
                    updateModelState(spec.id, VlmModelDownloadState.NotInstalled)
                }
            }

        private suspend fun readStoredCustomRecords(): List<CustomVlmModelRecord> {
            val json = preferencesManager.preferencesFlow.first().customVlmModelsJson
            return CustomVlmModelHelper.decodeRecords(json)
        }

        private suspend fun downloadAndVerifyArtifact(
            spec: VlmModelSpec,
            artifact: VlmModelArtifact,
            targetFile: File,
            fileIndex: Int,
            totalFiles: Int,
            baseBytesCompleted: Long,
        ): Long {
            val partFile = File(targetFile.parentFile, "${artifact.fileName}.part")
            val existingPartBytes = if (partFile.isFile) partFile.length() else 0L

            val requestBuilder = Request.Builder().url(artifact.downloadUrl)
            val canRequestRange =
                existingPartBytes > 0L &&
                    (artifact.sizeBytes <= 0L || existingPartBytes < artifact.sizeBytes)
            if (canRequestRange) {
                requestBuilder.header("Range", "bytes=$existingPartBytes-")
            }

            val call = downloadClient.newCall(requestBuilder.build())
            val response = call.execute()
            var finalFileBytes = 0L
            response.use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IOException("HTTP ${resp.code} while downloading ${artifact.fileName}")
                }

                val isResuming = resp.code == 206 && existingPartBytes > 0L
                val startOffset = if (isResuming) existingPartBytes else 0L
                if (!isResuming && partFile.exists()) {
                    partFile.delete()
                }

                val body = resp.body ?: throw IOException("Empty response body for ${artifact.fileName}")
                val contentLength = body.contentLength()
                val fileTotalBytes =
                    when {
                        artifact.sizeBytes > 0L -> artifact.sizeBytes
                        contentLength > 0L -> startOffset + contentLength
                        else -> 0L
                    }
                val reportedTotalBytes =
                    when {
                        spec.totalSizeBytes > 0L -> spec.totalSizeBytes
                        fileTotalBytes > 0L -> baseBytesCompleted + fileTotalBytes
                        else -> 0L
                    }

                val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                var downloadedForFile = startOffset
                var lastReportedAt = 0L

                updateModelState(
                    spec.id,
                    VlmModelDownloadState.Downloading(
                        modelId = spec.id,
                        bytesDownloaded = baseBytesCompleted + downloadedForFile,
                        totalBytes = reportedTotalBytes,
                        currentFileName = artifact.fileName,
                        currentFileIndex = fileIndex,
                        totalFiles = totalFiles,
                    ),
                )

                FileOutputStream(partFile, isResuming).use { output ->
                    body.byteStream().use { input ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedForFile += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportedAt >= PROGRESS_UPDATE_INTERVAL_MS) {
                                lastReportedAt = now
                                updateModelState(
                                    spec.id,
                                    VlmModelDownloadState.Downloading(
                                        modelId = spec.id,
                                        bytesDownloaded = baseBytesCompleted + downloadedForFile,
                                        totalBytes = reportedTotalBytes,
                                        currentFileName = artifact.fileName,
                                        currentFileIndex = fileIndex,
                                        totalFiles = totalFiles,
                                    ),
                                )
                            }
                        }
                    }
                }
                finalFileBytes = downloadedForFile
            }

            coroutineContext.ensureActive()
            updateModelState(
                spec.id,
                VlmModelDownloadState.Verifying(
                    modelId = spec.id,
                    currentFileName = artifact.fileName,
                ),
            )

            try {
                verifyGgufMagicHeader(partFile, artifact.fileName)
                if (artifact.sha256.isNotBlank()) {
                    val actualSha256 = computeSha256(partFile)
                    if (!actualSha256.equals(artifact.sha256, ignoreCase = true)) {
                        throw IOException(
                            "Checksum mismatch for ${artifact.fileName} " +
                                "(expected ${artifact.sha256.take(12)}…, got ${actualSha256.take(12)}…)",
                        )
                    }
                }
            } catch (e: Exception) {
                partFile.delete()
                throw e
            }

            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!partFile.renameTo(targetFile)) {
                throw IOException("Could not finalize downloaded file ${artifact.fileName}")
            }
            return finalFileBytes
        }

        private fun verifyGgufMagicHeader(
            file: File,
            fileName: String,
        ) {
            if (!file.isFile || file.length() < GGUF_MAGIC.size) {
                throw IOException("$fileName is empty or not a valid GGUF file.")
            }
            val header = ByteArray(GGUF_MAGIC.size)
            FileInputStream(file).use { input ->
                val read = input.read(header)
                if (read != GGUF_MAGIC.size || !header.contentEquals(GGUF_MAGIC)) {
                    throw IOException("$fileName is not a valid GGUF file (missing GGUF header).")
                }
            }
        }

        private suspend fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
            FileInputStream(file).use { input ->
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        private fun queryUriDisplayName(uri: Uri): String? =
            runCatching {
                context.contentResolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) cursor.getString(idx) else null
                        } else {
                            null
                        }
                    }
            }.getOrNull() ?: uri.lastPathSegment

        private fun queryUriSize(uri: Uri): Long =
            runCatching {
                context.contentResolver
                    .query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
                        } else {
                            0L
                        }
                    }
            }.getOrNull() ?: 0L

        private fun calculateRemainingBytesNeeded(spec: VlmModelSpec): Long {
            var remaining = 0L
            for (artifact in spec.artifacts) {
                if (artifact.sizeBytes <= 0L) continue
                val finalFile = artifactFile(spec, artifact)
                if (finalFile.isFile && finalFile.length() == artifact.sizeBytes) {
                    continue
                }
                val partFile = File(finalFile.parentFile, "${artifact.fileName}.part")
                val partBytes = if (partFile.isFile) partFile.length().coerceAtMost(artifact.sizeBytes) else 0L
                remaining += (artifact.sizeBytes - partBytes).coerceAtLeast(0L)
            }
            return remaining
        }

        private fun inspectModelOnDisk(spec: VlmModelSpec): VlmModelDownloadState {
            val modelFile = artifactFile(spec, spec.modelArtifact)
            val mmprojFile = artifactFile(spec, spec.mmprojArtifact)
            return if (modelFile.isFile && modelFile.length() > 0L && mmprojFile.isFile && mmprojFile.length() > 0L) {
                VlmModelDownloadState.Installed(
                    modelId = spec.id,
                    totalBytesOnDisk = modelFile.length() + mmprojFile.length(),
                )
            } else {
                VlmModelDownloadState.NotInstalled
            }
        }

        private fun modelDir(spec: VlmModelSpec): File = File(modelsRootDir, spec.id)

        private fun artifactFile(
            spec: VlmModelSpec,
            artifact: VlmModelArtifact,
        ): File = File(modelDir(spec), artifact.fileName)

        private fun updateModelState(
            modelId: String,
            state: VlmModelDownloadState,
        ) {
            _modelStates.update { current -> current + (modelId to state) }
        }

        companion object {
            private const val MODELS_DIR_NAME = "vlm_models"
            private const val DOWNLOAD_BUFFER_SIZE = 64 * 1024
            private const val PROGRESS_UPDATE_INTERVAL_MS = 200L
            private const val MIN_FREE_SPACE_BUFFER_BYTES = 200L * 1024L * 1024L
            private val GGUF_MAGIC = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())

            internal fun formatGigabytes(bytes: Long): String = "%.2f".format(bytes.toDouble() / (1024.0 * 1024.0 * 1024.0))
        }
    }
