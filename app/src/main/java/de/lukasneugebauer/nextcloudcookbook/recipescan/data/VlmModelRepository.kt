package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import de.lukasneugebauer.nextcloudcookbook.core.data.PreferencesManager
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.jni.LlamaMtmdBridge
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.DeviceCapabilityInfo
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.InstalledModelPaths
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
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
import kotlinx.coroutines.flow.map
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
 * Manages optional on-device VLM GGUF + mmproj model files in app-private storage.
 * Supports resumable streaming downloads via OkHttp, SHA-256 verification, cancellation,
 * disk/RAM checks, and deletion.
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

        private val _modelStates = MutableStateFlow<Map<String, VlmModelDownloadState>>(emptyMap())
        val modelStates: StateFlow<Map<String, VlmModelDownloadState>> = _modelStates.asStateFlow()

        private val activeJobs = mutableMapOf<String, Job>()

        val selectedModelIdFlow: Flow<String> =
            preferencesManager.preferencesFlow.map { VlmModelCatalog.findById(it.selectedVlmModelId).id }

        val localThinkingConfigFlow: Flow<VlmThinkingConfig> =
            preferencesManager.preferencesFlow.map { preferences ->
                VlmThinkingConfig(
                    enabled = preferences.localVlmThinkingEnabled,
                    effort = VlmThinkingEffort.fromStorageValue(preferences.localVlmThinkingEffort),
                )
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
            refreshInstalledStates()
            pruneRetiredModels()
        }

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
                VlmModelCatalog.allModels.associate { spec ->
                    val existingState = current[spec.id]
                    val state =
                        when {
                            existingState is VlmModelDownloadState.Downloading ||
                                existingState is VlmModelDownloadState.Verifying -> existingState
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
            val spec = VlmModelCatalog.findById(modelId)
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

        fun getAnyInstalledModel(): InstalledModelPaths? = VlmModelCatalog.allModels.firstNotNullOfOrNull { getInstalledModelPaths(it.id) }

        suspend fun selectModel(modelId: String) {
            preferencesManager.updateSelectedVlmModelId(modelId)
            preferencesManager.updateUseOpenAiCompatible(false)
        }

        suspend fun setLocalThinkingEnabled(enabled: Boolean) {
            preferencesManager.updateLocalVlmThinkingEnabled(enabled)
        }

        suspend fun setLocalThinkingEffort(effort: VlmThinkingEffort) {
            preferencesManager.updateLocalVlmThinkingEffort(effort.apiValue)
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

        fun startDownload(modelId: String) {
            val spec = VlmModelCatalog.findById(modelId)
            if (activeJobs[spec.id]?.isActive == true) return

            val job =
                applicationScope.launch(Dispatchers.IO) {
                    try {
                        val capability = getDeviceCapabilityInfo()
                        val remainingBytesNeeded = calculateRemainingBytesNeeded(spec)
                        if (capability.availableStorageBytes < remainingBytesNeeded + MIN_FREE_SPACE_BUFFER_BYTES) {
                            updateModelState(
                                spec.id,
                                VlmModelDownloadState.Error(
                                    modelId = spec.id,
                                    message =
                                        "Insufficient free storage. Need at least " +
                                            "${formatGigabytes(remainingBytesNeeded + MIN_FREE_SPACE_BUFFER_BYTES)} GB free.",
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
                            if (targetFile.isFile && targetFile.length() == artifact.sizeBytes) {
                                completedArtifactsBytes += artifact.sizeBytes
                                return@forEachIndexed
                            }

                            downloadAndVerifyArtifact(
                                spec = spec,
                                artifact = artifact,
                                targetFile = targetFile,
                                fileIndex = index + 1,
                                totalFiles = artifacts.size,
                                baseBytesCompleted = completedArtifactsBytes,
                            )
                            completedArtifactsBytes += artifact.sizeBytes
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
            val spec = VlmModelCatalog.findById(modelId)
            updateModelState(spec.id, inspectModelOnDisk(spec))
        }

        suspend fun deleteModel(modelId: String) =
            withContext(Dispatchers.IO) {
                activeJobs.remove(modelId)?.cancel()
                val spec = VlmModelCatalog.findById(modelId)
                val dir = modelDir(spec)
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
                updateModelState(spec.id, VlmModelDownloadState.NotInstalled)
            }

        private suspend fun downloadAndVerifyArtifact(
            spec: VlmModelSpec,
            artifact: VlmModelArtifact,
            targetFile: File,
            fileIndex: Int,
            totalFiles: Int,
            baseBytesCompleted: Long,
        ) {
            val partFile = File(targetFile.parentFile, "${artifact.fileName}.part")
            val existingPartBytes = if (partFile.isFile) partFile.length() else 0L

            val requestBuilder = Request.Builder().url(artifact.downloadUrl)
            if (existingPartBytes > 0L && existingPartBytes < artifact.sizeBytes) {
                requestBuilder.header("Range", "bytes=$existingPartBytes-")
            }

            val call = downloadClient.newCall(requestBuilder.build())
            val response = call.execute()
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
                val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                var downloadedForFile = startOffset
                var lastReportedAt = 0L

                updateModelState(
                    spec.id,
                    VlmModelDownloadState.Downloading(
                        modelId = spec.id,
                        bytesDownloaded = baseBytesCompleted + downloadedForFile,
                        totalBytes = spec.totalSizeBytes,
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
                                        totalBytes = spec.totalSizeBytes,
                                        currentFileName = artifact.fileName,
                                        currentFileIndex = fileIndex,
                                        totalFiles = totalFiles,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            coroutineContext.ensureActive()
            updateModelState(
                spec.id,
                VlmModelDownloadState.Verifying(
                    modelId = spec.id,
                    currentFileName = artifact.fileName,
                ),
            )

            val actualSha256 = computeSha256(partFile)
            if (!actualSha256.equals(artifact.sha256, ignoreCase = true)) {
                partFile.delete()
                throw IOException(
                    "Checksum mismatch for ${artifact.fileName} (expected ${artifact.sha256.take(12)}…, got ${actualSha256.take(12)}…)",
                )
            }

            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!partFile.renameTo(targetFile)) {
                throw IOException("Could not finalize downloaded file ${artifact.fileName}")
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

        private fun calculateRemainingBytesNeeded(spec: VlmModelSpec): Long {
            var remaining = 0L
            for (artifact in spec.artifacts) {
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

            internal fun formatGigabytes(bytes: Long): String = "%.2f".format(bytes.toDouble() / (1024.0 * 1024.0 * 1024.0))
        }
    }
