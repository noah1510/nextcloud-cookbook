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

    private val libraryLoaded: Boolean by lazy {
        try {
            System.loadLibrary("nc_cookbook_vlm")
            true
        } catch (e: UnsatisfiedLinkError) {
            Timber.w(e, "Native VLM library libnc_cookbook_vlm.so is not bundled in this APK.")
            false
        }
    }

    private val isBusy = AtomicBoolean(false)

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
        callback: ProgressCallback,
    ): String

    @JvmStatic
    private external fun nativeCancelInference()
}
