package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.util.UiText
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.jni.LlamaMtmdBridge
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.LocalBenchmarkTimings
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckId
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckResult
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckStatus
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmConfigurationCheckCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmModelSpec
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeJsonGrammar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.max

/**
 * Verifies the selected on-device model: native runtime availability, installed files,
 * successful model + vision projector loading, the active execution device (CPU/GPU),
 * and a short benchmark extrapolated to a full recipe scan.
 */
@Singleton
class LocalConfigurationDiagnostics
    @Inject
    constructor(
        private val modelRepository: VlmModelRepository,
        private val imagePreprocessor: VlmImagePreprocessor,
    ) {
        suspend fun test(
            spec: VlmModelSpec,
            onUpdate: (List<VlmCheckResult>) -> Unit,
        ): List<VlmCheckResult> =
            withContext(Dispatchers.IO) {
                var results = VlmConfigurationCheckCatalog.pending(VlmConfigurationCheckCatalog.localChecks)

                fun publish() {
                    onUpdate(results.toList())
                }

                fun update(
                    id: VlmCheckId,
                    status: VlmCheckStatus,
                    detail: UiText? = null,
                    remediation: UiText? = null,
                ) {
                    results =
                        results.map { result ->
                            if (result.id == id) {
                                VlmCheckResult(
                                    id = id,
                                    status = status,
                                    detail = detail,
                                    remediation = remediation,
                                )
                            } else {
                                result
                            }
                        }
                    publish()
                }

                fun skip(ids: List<VlmCheckId>) {
                    val skippedDetail = UiText.StringResource(R.string.vlm_test_skipped_dependency)
                    results =
                        results.map { result ->
                            if (result.id in ids) {
                                result.copy(
                                    status = VlmCheckStatus.Skipped,
                                    detail = skippedDetail,
                                    remediation = null,
                                )
                            } else {
                                result
                            }
                        }
                    publish()
                }

                fun reportDeviceBackend() {
                    update(VlmCheckId.LocalInferenceDevice, VlmCheckStatus.Running)
                    val deviceResult = buildDeviceCheckResult()
                    results = results.map { if (it.id == VlmCheckId.LocalInferenceDevice) deviceResult else it }
                    publish()
                }

                update(VlmCheckId.LocalRuntime, VlmCheckStatus.Running)
                if (!LlamaMtmdBridge.isNativeLibraryAvailable()) {
                    update(
                        id = VlmCheckId.LocalRuntime,
                        status = VlmCheckStatus.Failed,
                        detail = UiText.StringResource(R.string.vlm_test_local_runtime_missing_detail),
                        remediation = UiText.StringResource(R.string.vlm_test_local_fix_runtime),
                    )
                    skip(
                        listOf(
                            VlmCheckId.LocalModelInstalled,
                            VlmCheckId.LocalModelLoad,
                            VlmCheckId.LocalInferenceDevice,
                            VlmCheckId.LocalPerformance,
                        ),
                    )
                    return@withContext results
                }
                update(
                    id = VlmCheckId.LocalRuntime,
                    status = VlmCheckStatus.Passed,
                    detail = UiText.StringResource(R.string.vlm_test_local_runtime_ok),
                )

                update(VlmCheckId.LocalModelInstalled, VlmCheckStatus.Running)
                val paths = modelRepository.getInstalledModelPaths(spec.id)
                if (paths == null) {
                    update(
                        id = VlmCheckId.LocalModelInstalled,
                        status = VlmCheckStatus.Failed,
                        detail =
                            UiText.StringResource(
                                R.string.vlm_test_local_installed_missing_detail,
                                spec.displayName,
                            ),
                        remediation = UiText.StringResource(R.string.vlm_test_local_fix_installed),
                    )
                    skip(
                        listOf(
                            VlmCheckId.LocalModelLoad,
                            VlmCheckId.LocalInferenceDevice,
                            VlmCheckId.LocalPerformance,
                        ),
                    )
                    return@withContext results
                }
                update(
                    id = VlmCheckId.LocalModelInstalled,
                    status = VlmCheckStatus.Passed,
                    detail = UiText.StringResource(R.string.vlm_test_local_installed_ok, spec.displayName),
                )

                update(VlmCheckId.LocalModelLoad, VlmCheckStatus.Running)
                val preparedImage =
                    try {
                        imagePreprocessor.createDiagnosticImageForLocal(BENCHMARK_IMAGE_DIMENSION)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        update(
                            id = VlmCheckId.LocalModelLoad,
                            status = VlmCheckStatus.Failed,
                            detail = UiText.StringResource(R.string.vlm_test_local_error_detail, describeLocalError(e)),
                            remediation = UiText.StringResource(R.string.vlm_test_local_fix_load),
                        )
                        skip(listOf(VlmCheckId.LocalPerformance))
                        return@withContext results
                    }
                val sampling = spec.samplingConfig
                var failure: Exception? = null
                var attemptStartAtNs = System.nanoTime()
                var loadDoneAtNs = 0L
                var encodeStartAtNs = 0L
                var generationStartAtNs = 0L
                var generatedTokenCount = 0
                var lastLoadPercent = -1
                var lastReportedTokens = -1
                var deviceReported = false

                fun markModelLoaded(nowNs: Long) {
                    if (loadDoneAtNs != 0L) return
                    loadDoneAtNs = nowNs
                    val loadMs = ((loadDoneAtNs - attemptStartAtNs).coerceAtLeast(0L)) / NANOS_PER_MILLI
                    update(
                        id = VlmCheckId.LocalModelLoad,
                        status = VlmCheckStatus.Passed,
                        detail = UiText.StringResource(R.string.vlm_test_local_load_ok, loadMs / 1000.0),
                    )
                    reportDeviceBackend()
                    deviceReported = true
                }

                try {
                    coroutineContext.ensureActive()
                    LlamaMtmdBridge.extractRecipeJson(
                        modelPath = paths.modelPath,
                        mmprojPath = paths.mmprojPath,
                        rgbBytes = preparedImage.rgbBytes,
                        imageWidth = preparedImage.width,
                        imageHeight = preparedImage.height,
                        systemPrompt = RecipeJsonGrammar.SYSTEM_PROMPT,
                        userPrompt = RecipeJsonGrammar.USER_PROMPT,
                        assistantPrefix = spec.disableThinkingPrefix,
                        gbnfGrammar = RecipeJsonGrammar.GBNF,
                        nThreads = LlamaVlmRecipeExtractor.selectOptimalThreadCount(),
                        nCtx = BENCHMARK_CONTEXT_TOKENS,
                        temperature = sampling.temperature,
                        topK = sampling.topK,
                        topP = sampling.topP,
                        minP = sampling.minP,
                        repeatPenalty = sampling.repeatPenalty,
                        maxTokens = BENCHMARK_MAX_TOKENS,
                        callback =
                            object : LlamaMtmdBridge.ProgressCallback {
                                override fun onStage(
                                    stage: Int,
                                    progress: Float,
                                    tokensGenerated: Int,
                                    tokenPiece: String,
                                ) {
                                    if (!coroutineContext.isActive) {
                                        LlamaMtmdBridge.cancelInference()
                                        return
                                    }
                                    val now = System.nanoTime()
                                    when (stage) {
                                        LlamaMtmdBridge.STAGE_LOADING_MODEL -> {
                                            if (progress >= 0.999f) {
                                                markModelLoaded(now)
                                                return
                                            }
                                            if (loadDoneAtNs != 0L || (progress <= 0.0f && lastLoadPercent > 0)) {
                                                attemptStartAtNs = now
                                                loadDoneAtNs = 0L
                                                encodeStartAtNs = 0L
                                                generationStartAtNs = 0L
                                                generatedTokenCount = 0
                                                lastLoadPercent = -1
                                                lastReportedTokens = -1
                                                deviceReported = false
                                                update(VlmCheckId.LocalInferenceDevice, VlmCheckStatus.Pending)
                                                update(VlmCheckId.LocalPerformance, VlmCheckStatus.Pending)
                                            }
                                            val percent = (progress * 100f).toInt().coerceIn(0, 99)
                                            if (percent != lastLoadPercent) {
                                                lastLoadPercent = percent
                                                update(
                                                    id = VlmCheckId.LocalModelLoad,
                                                    status = VlmCheckStatus.Running,
                                                    detail =
                                                        UiText.StringResource(
                                                            R.string.vlm_test_local_load_progress,
                                                            percent,
                                                        ),
                                                )
                                            }
                                        }

                                        LlamaMtmdBridge.STAGE_ENCODING_IMAGE -> {
                                            markModelLoaded(now)
                                            if (encodeStartAtNs == 0L) {
                                                encodeStartAtNs = now
                                                update(
                                                    id = VlmCheckId.LocalPerformance,
                                                    status = VlmCheckStatus.Running,
                                                    detail =
                                                        UiText.StringResource(
                                                            R.string.vlm_test_local_performance_encoding,
                                                        ),
                                                )
                                            }
                                        }

                                        LlamaMtmdBridge.STAGE_GENERATING -> {
                                            markModelLoaded(now)
                                            if (encodeStartAtNs == 0L) {
                                                encodeStartAtNs = now
                                            }
                                            if (generationStartAtNs == 0L) {
                                                generationStartAtNs = now
                                            }
                                            if (tokensGenerated > generatedTokenCount) {
                                                generatedTokenCount = tokensGenerated
                                            }
                                            if (generatedTokenCount != lastReportedTokens) {
                                                lastReportedTokens = generatedTokenCount
                                                update(
                                                    id = VlmCheckId.LocalPerformance,
                                                    status = VlmCheckStatus.Running,
                                                    detail =
                                                        UiText.StringResource(
                                                            R.string.vlm_test_local_performance_generating,
                                                            generatedTokenCount,
                                                            BENCHMARK_MAX_TOKENS,
                                                        ),
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                    )
                } catch (e: CancellationException) {
                    LlamaMtmdBridge.cancelInference()
                    throw e
                } catch (e: Exception) {
                    failure = e
                }

                val endAtNs = System.nanoTime()
                coroutineContext.ensureActive()

                val error = failure
                val modelLoaded = loadDoneAtNs != 0L
                if (error != null) {
                    if (!modelLoaded) {
                        val errorText = describeLocalError(error)
                        val busy = error.message.orEmpty().contains("already running", ignoreCase = true)
                        update(
                            id = VlmCheckId.LocalModelLoad,
                            status = VlmCheckStatus.Failed,
                            detail = UiText.StringResource(R.string.vlm_test_local_error_detail, errorText),
                            remediation =
                                UiText.StringResource(
                                    if (busy) {
                                        R.string.vlm_test_local_fix_busy
                                    } else {
                                        R.string.vlm_test_local_fix_load
                                    },
                                ),
                        )
                        reportDeviceBackend()
                        skip(listOf(VlmCheckId.LocalPerformance))
                        return@withContext results
                    }

                    if (!deviceReported) {
                        val loadMs = ((loadDoneAtNs - attemptStartAtNs).coerceAtLeast(0L)) / NANOS_PER_MILLI
                        update(
                            id = VlmCheckId.LocalModelLoad,
                            status = VlmCheckStatus.Passed,
                            detail = UiText.StringResource(R.string.vlm_test_local_load_ok, loadMs / 1000.0),
                        )
                        reportDeviceBackend()
                    }
                    update(
                        id = VlmCheckId.LocalPerformance,
                        status = VlmCheckStatus.Failed,
                        detail =
                            UiText.StringResource(
                                R.string.vlm_test_local_error_detail,
                                describeLocalError(error),
                            ),
                        remediation = UiText.StringResource(R.string.vlm_test_local_fix_inference),
                    )
                    return@withContext results
                }

                val effectiveLoadDoneAtNs = if (loadDoneAtNs != 0L) loadDoneAtNs else endAtNs
                val loadMs = ((effectiveLoadDoneAtNs - attemptStartAtNs).coerceAtLeast(0L)) / NANOS_PER_MILLI
                if (!deviceReported) {
                    update(
                        id = VlmCheckId.LocalModelLoad,
                        status = VlmCheckStatus.Passed,
                        detail = UiText.StringResource(R.string.vlm_test_local_load_ok, loadMs / 1000.0),
                    )
                    reportDeviceBackend()
                }
                val encodeStart = if (encodeStartAtNs != 0L) encodeStartAtNs else effectiveLoadDoneAtNs
                val generationStart = if (generationStartAtNs != 0L) generationStartAtNs else endAtNs
                val imageEncodeMs = ((generationStart - encodeStart).coerceAtLeast(0L)) / NANOS_PER_MILLI
                val generationMs = ((endAtNs - generationStart).coerceAtLeast(0L)) / NANOS_PER_MILLI
                val timings =
                    LocalBenchmarkTimings(
                        modelLoadMs = loadMs,
                        imageEncodeMs = imageEncodeMs,
                        generationMs = generationMs,
                        tokensGenerated = generatedTokenCount,
                        benchmarkImageDimension = max(preparedImage.width, preparedImage.height),
                        targetImageDimension = max(spec.maxImageDimension, 1),
                    )

                if (!timings.isUsable) {
                    update(
                        id = VlmCheckId.LocalPerformance,
                        status = VlmCheckStatus.Failed,
                        detail = UiText.StringResource(R.string.vlm_test_local_performance_failed_detail),
                        remediation = UiText.StringResource(R.string.vlm_test_local_fix_inference),
                    )
                    return@withContext results
                }

                val estimatedSeconds = timings.estimatedTotalSeconds
                val detail =
                    UiText.StringResource(
                        R.string.vlm_test_local_performance_ok,
                        estimatedSeconds,
                        timings.modelLoadMs / 1000.0,
                        timings.estimatedImageEncodeMs / 1000.0,
                        timings.estimatedExtractionMs / 1000.0,
                        timings.tokensPerSecond,
                        timings.tokensGenerated,
                    )
                if (estimatedSeconds > SLOW_SCAN_WARNING_SECONDS) {
                    update(
                        id = VlmCheckId.LocalPerformance,
                        status = VlmCheckStatus.Warning,
                        detail = detail,
                        remediation =
                            UiText.StringResource(
                                R.string.vlm_test_local_performance_slow_warning,
                                estimatedSeconds,
                            ),
                    )
                } else {
                    update(
                        id = VlmCheckId.LocalPerformance,
                        status = VlmCheckStatus.Passed,
                        detail = detail,
                    )
                }
                return@withContext results
            }

        private fun buildDeviceCheckResult(): VlmCheckResult {
            val backend =
                LlamaMtmdBridge.getExecutionBackend()
                    ?: return VlmCheckResult(
                        id = VlmCheckId.LocalInferenceDevice,
                        status = VlmCheckStatus.Failed,
                        detail = UiText.StringResource(R.string.vlm_test_local_device_unknown),
                        remediation = UiText.StringResource(R.string.vlm_test_local_fix_device),
                    )
            val active = backend.activeBackend
            val isGpu =
                active.contains("GPU", ignoreCase = true) ||
                    active.contains("Vulkan", ignoreCase = true) ||
                    active.contains("Metal", ignoreCase = true) ||
                    active.contains("OpenCL", ignoreCase = true)
            return if (isGpu) {
                val label =
                    buildString {
                        append(active)
                        if (backend.gpuDevices.isNotEmpty()) {
                            append(" (")
                            append(backend.gpuDevices.joinToString(", "))
                            append(")")
                        }
                    }
                VlmCheckResult(
                    id = VlmCheckId.LocalInferenceDevice,
                    status = VlmCheckStatus.Passed,
                    detail = UiText.StringResource(R.string.vlm_test_local_device_gpu, label),
                )
            } else {
                VlmCheckResult(
                    id = VlmCheckId.LocalInferenceDevice,
                    status = VlmCheckStatus.Passed,
                    detail =
                        if (backend.gpuDevices.isNotEmpty()) {
                            UiText.StringResource(
                                R.string.vlm_test_local_device_cpu_with_gpu,
                                backend.gpuDevices.joinToString(", "),
                            )
                        } else {
                            UiText.StringResource(R.string.vlm_test_local_device_cpu)
                        },
                )
            }
        }

        private fun describeLocalError(error: Throwable): String {
            val message = error.message?.trim().orEmpty()
            return message.ifEmpty { error.javaClass.simpleName }
        }

        companion object {
            private const val BENCHMARK_IMAGE_DIMENSION = VlmImagePreprocessor.DIAGNOSTIC_IMAGE_DIMENSION
            private const val BENCHMARK_MAX_TOKENS = 24
            private const val BENCHMARK_CONTEXT_TOKENS = 4096
            private const val NANOS_PER_MILLI = 1_000_000L
            private const val SLOW_SCAN_WARNING_SECONDS = 120.0
        }
    }
