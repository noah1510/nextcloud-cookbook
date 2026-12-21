package de.lukasneugebauer.nextcloudcookbook.recipescan.data.jni

import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * JNI bridge to the native llama.cpp + libmtmd (`libnc_cookbook_vlm.so`) library.
 *
 * The native library is built from upstream llama.cpp sources via CMake/NDK when `llama.cpp`
 * sources are present (see `docs/vlm-recipe-scan.md` and `scripts/fetch-llama-cpp.sh`).
 * When built without native sources, [isNativeLibraryAvailable] returns `false` so the rest
 * of the app builds and runs cleanly without crashing.
 */
object LlamaMtmdBridge {
    const val STAGE_LOADING_MODEL = 1
    const val STAGE_ENCODING_IMAGE = 2
    const val STAGE_GENERATING = 3
    const val STAGE_THINKING = 4

    @Volatile
    private var nativeLibraryDir: String? = null

    private val libraryLoadedState = AtomicBoolean(false)

    private val libraryLoaded: Boolean by lazy {
        try {
            System.loadLibrary("nc_cookbook_vlm")
            libraryLoadedState.set(true)
            nativeLibraryDir?.takeIf { it.isNotBlank() }?.let { dir ->
                nativeSetBackendSearchDir(dir)
            }
            true
        } catch (e: UnsatisfiedLinkError) {
            Timber.w(e, "Native VLM library libnc_cookbook_vlm.so is not bundled in this APK.")
            false
        }
    }

    private val isBusy = AtomicBoolean(false)

    /**
     * Records the app's native library directory so ggml's dynamic backend loader can
     * discover the best CPU variant (e.g. ARMv8.2+ dotprod/fp16) and Vulkan backend
     * without eagerly loading native libraries at app startup.
     */
    fun initialize(nativeLibDir: String?) {
        val normalized = nativeLibDir?.trim()?.takeIf { it.isNotEmpty() } ?: return
        nativeLibraryDir = normalized
        if (libraryLoadedState.get()) {
            nativeSetBackendSearchDir(normalized)
        }
    }

    fun isNativeLibraryAvailable(): Boolean = libraryLoaded

    interface ProgressCallback {
        fun onStage(
            stage: Int,
            progress: Float,
            tokensGenerated: Int,
            tokenPiece: String,
        )
    }

    fun extractRecipeJson(
        modelPath: String,
        mmprojPath: String,
        rgbBytes: ByteArray,
        imageWidth: Int,
        imageHeight: Int,
        systemPrompt: String,
        userPrompt: String,
        assistantPrefix: String,
        gbnfGrammar: String,
        nThreads: Int,
        nCtx: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        minP: Float,
        repeatPenalty: Float,
        maxTokens: Int,
        thinkingStopMarker: String = "",
        maxThinkingTokens: Int = 0,
        callback: ProgressCallback,
    ): String {
        check(libraryLoaded) {
            "Native llama.cpp multimodal runtime (libnc_cookbook_vlm.so) is not included in this build."
        }
        check(isBusy.compareAndSet(false, true)) {
            "A local VLM inference job is already running."
        }
        return try {
            nativeExtractRecipeJson(
                modelPath = modelPath,
                mmprojPath = mmprojPath,
                rgbBytes = rgbBytes,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                assistantPrefix = assistantPrefix,
                gbnfGrammar = gbnfGrammar,
                nThreads = nThreads,
                nCtx = nCtx,
                temperature = temperature,
                topK = topK,
                topP = topP,
                minP = minP,
                repeatPenalty = repeatPenalty,
                maxTokens = maxTokens,
                thinkingStopMarker = thinkingStopMarker,
                maxThinkingTokens = maxThinkingTokens,
                callback = callback,
            )
        } finally {
            isBusy.set(false)
        }
    }

    fun cancelInference() {
        if (libraryLoaded) {
            nativeCancelInference()
        }
    }

    data class NativeExecutionBackend(
        val activeBackend: String,
        val gpuDevices: List<String>,
    )

    /**
     * Returns which device the native inference currently executes on (CPU or GPU) and
     * which GPU backends are registered in the ggml runtime.
     */
    fun getExecutionBackend(): NativeExecutionBackend? {
        if (!libraryLoaded) return null
        return runCatching { parseExecutionBackend(nativeGetExecutionBackend()) }.getOrNull()
    }

    internal fun parseExecutionBackend(raw: String): NativeExecutionBackend {
        val lines =
            raw
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()
        val active =
            lines
                .firstOrNull()
                ?.substringBefore('\t')
                ?.trim()
                .orEmpty()
                .ifEmpty { "CPU" }
        val gpuDevices =
            lines
                .drop(1)
                .mapNotNull { line ->
                    val parts = line.split('\t')
                    if (!parts.firstOrNull().equals("GPU", ignoreCase = true)) {
                        null
                    } else {
                        parts
                            .drop(1)
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .joinToString(" ")
                            .takeIf { it.isNotEmpty() }
                    }
                }
        return NativeExecutionBackend(activeBackend = active, gpuDevices = gpuDevices)
    }

    @JvmStatic
    private external fun nativeSetBackendSearchDir(nativeLibDir: String)

    @JvmStatic
    private external fun nativeGetExecutionBackend(): String

    @JvmStatic
    private external fun nativeExtractRecipeJson(
        modelPath: String,
        mmprojPath: String,
        rgbBytes: ByteArray,
        imageWidth: Int,
        imageHeight: Int,
        systemPrompt: String,
        userPrompt: String,
        assistantPrefix: String,
        gbnfGrammar: String,
        nThreads: Int,
        nCtx: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        minP: Float,
        repeatPenalty: Float,
        maxTokens: Int,
        thinkingStopMarker: String,
        maxThinkingTokens: Int,
        callback: ProgressCallback,
    ): String

    @JvmStatic
    private external fun nativeCancelInference()
}
