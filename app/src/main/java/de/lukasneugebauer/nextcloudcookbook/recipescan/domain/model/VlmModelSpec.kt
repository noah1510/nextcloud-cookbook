package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

data class VlmModelArtifact(
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
)

data class VlmSamplingConfig(
    val temperature: Float,
    val topK: Int,
    val topP: Float,
    val minP: Float,
    val repeatPenalty: Float,
    val maxTokens: Int = 1024,
)

data class VlmModelSpec(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val licenseName: String,
    val licenseUrl: String,
    val modelArtifact: VlmModelArtifact,
    val mmprojArtifact: VlmModelArtifact,
    val recommendedMinRamGb: Int,
    val estimatedInferenceRamGb: Float,
    val maxImageDimension: Int,
    val supportsThinking: Boolean = false,
    val enableThinkingPrefix: String = "",
    val disableThinkingPrefix: String = "",
    val thinkingStopMarker: String = "",
    val maxThinkingTokens: Int = 0,
    val supportedThinkingEfforts: List<VlmThinkingEffort> = emptyList(),
    val samplingConfig: VlmSamplingConfig,
    val isRecommended: Boolean = false,
) {
    val totalSizeBytes: Long
        get() = modelArtifact.sizeBytes + mmprojArtifact.sizeBytes

    val artifacts: List<VlmModelArtifact>
        get() = listOf(modelArtifact, mmprojArtifact)

    val supportsThinkingEffort: Boolean
        get() = supportsThinking && supportedThinkingEfforts.isNotEmpty()
}

object VlmModelCatalog {
    const val DEFAULT_MODEL_ID = "lfm3-vl-2b-qad-q4_0"

    val LFM3_VL_2B_QAD_Q4_0 =
        VlmModelSpec(
            id = DEFAULT_MODEL_ID,
            displayName = "LFM3-VL-2B (QAD Q4_0)",
            subtitle = "Liquid AI · ~1.2 GB · Recommended quality & speed",
            licenseName = "LFM Open License v1.0",
            licenseUrl = "https://huggingface.co/LiquidAI/LFM3-VL-2B-GGUF/blob/main/LICENSE",
            modelArtifact =
                VlmModelArtifact(
                    fileName = "LFM3-VL-2B-QAD-Q4_0.gguf",
                    downloadUrl = "https://huggingface.co/LiquidAI/LFM3-VL-2B-GGUF/resolve/main/LFM3-VL-2B-QAD-Q4_0.gguf",
                    sizeBytes = 1_049_615_648L,
                    sha256 = "621c455376cb96a20891697deb9975c6fb47dd5ea98ed3ad1f3b7e8f24f0b1e6",
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = "mmproj-LFM3-VL-2B-Q8_0.gguf",
                    downloadUrl = "https://huggingface.co/LiquidAI/LFM3-VL-2B-GGUF/resolve/main/mmproj-LFM3-VL-2B-Q8_0.gguf",
                    sizeBytes = 203_031_872L,
                    sha256 = "c5c5b58d544a18da919172d2d0368090ea1a4a351b6feb7f8a326a264a5918ab",
                ),
            recommendedMinRamGb = 6,
            estimatedInferenceRamGb = 2.6f,
            maxImageDimension = 1024,
            supportsThinking = true,
            enableThinkingPrefix = "<think>",
            disableThinkingPrefix = "<think></think>",
            thinkingStopMarker = "</think>",
            maxThinkingTokens = 1024,
            supportedThinkingEfforts = emptyList(),
            samplingConfig =
                VlmSamplingConfig(
                    temperature = 0.1f,
                    topK = 50,
                    topP = 1.0f,
                    minP = 0.0f,
                    repeatPenalty = 1.1f,
                    maxTokens = 1024,
                ),
            isRecommended = true,
        )

    val allModels: List<VlmModelSpec> =
        listOf(
            LFM3_VL_2B_QAD_Q4_0,
        )

    val retiredModelIds: Set<String> =
        setOf(
            "lfm2.5-vl-1.6b-q4_0",
        )

    fun findById(id: String?): VlmModelSpec = allModels.firstOrNull { it.id == id } ?: LFM3_VL_2B_QAD_Q4_0
}
