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
    val isCustom: Boolean = false,
) {
    val totalSizeBytes: Long
        get() = modelArtifact.sizeBytes + mmprojArtifact.sizeBytes

    val artifacts: List<VlmModelArtifact>
        get() = listOf(modelArtifact, mmprojArtifact)

    val supportsThinkingEffort: Boolean
        get() = supportsThinking && supportedThinkingEfforts.isNotEmpty()

    val hasDownloadUrls: Boolean
        get() = modelArtifact.downloadUrl.isNotBlank() && mmprojArtifact.downloadUrl.isNotBlank()
}

object VlmModelCatalog {
    const val DEFAULT_MODEL_ID = "lfm3-vl-2b-qad-q4_0"

    private const val APACHE_2_LICENSE_NAME = "Apache 2.0"
    private const val APACHE_2_LICENSE_URL = "https://www.apache.org/licenses/LICENSE-2.0"

    val DEFAULT_SAMPLING_CONFIG =
        VlmSamplingConfig(
            temperature = 0.1f,
            topK = 50,
            topP = 1.0f,
            minP = 0.0f,
            repeatPenalty = 1.1f,
            maxTokens = 1024,
        )

    val LFM3_VL_2B_QAD_Q4_0 =
        VlmModelSpec(
            id = DEFAULT_MODEL_ID,
            displayName = "LFM3-VL-2B (QAD Q4_0)",
            subtitle = "Liquid AI · ~1.17 GiB · Recommended quality & speed (Q4_0 KleidiAI)",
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
            samplingConfig = DEFAULT_SAMPLING_CONFIG,
            isRecommended = true,
        )

    val QWEN3_5_0_8B_Q4_0 =
        VlmModelSpec(
            id = "qwen3.5-0.8b-q4_0",
            displayName = "Qwen3.5-0.8B (Q4_0)",
            subtitle = "Qwen / ggml-org · ~0.63 GiB · Lightweight & fast on CPU (Q4_0 KleidiAI)",
            licenseName = APACHE_2_LICENSE_NAME,
            licenseUrl = APACHE_2_LICENSE_URL,
            modelArtifact =
                VlmModelArtifact(
                    fileName = "Qwen3.5-0.8B-Q4_0.gguf",
                    downloadUrl = "https://huggingface.co/ggml-org/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_0.gguf",
                    sizeBytes = 563_036_064L,
                    sha256 = "57d1997790d1744fba5b40a7317df71ea5e2acee28c47e78f0cce39c0703f8cf",
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = "mmproj-Qwen3.5-0.8B-Q8_0.gguf",
                    downloadUrl = "https://huggingface.co/ggml-org/Qwen3.5-0.8B-GGUF/resolve/main/mmproj-Qwen3.5-0.8B-Q8_0.gguf",
                    sizeBytes = 115_923_616L,
                    sha256 = "6c956be1be0cedf25f0c0452c0ec3d084608a5207ffca064f28ced88ace4d84d",
                ),
            recommendedMinRamGb = 4,
            estimatedInferenceRamGb = 1.5f,
            maxImageDimension = 1024,
            supportsThinking = true,
            enableThinkingPrefix = "<think>\n",
            disableThinkingPrefix = "<think>\n\n</think>\n\n",
            thinkingStopMarker = "</think>",
            maxThinkingTokens = 1024,
            samplingConfig = DEFAULT_SAMPLING_CONFIG,
        )

    val QWEN3_5_2B_Q4_K_M =
        VlmModelSpec(
            id = "qwen3.5-2b-q4_k_m",
            displayName = "Qwen3.5-2B (Q4_K_M)",
            subtitle = "Qwen · ~1.52 GiB · Strong multilingual vision & OCR (Q8_0 mmproj)",
            licenseName = APACHE_2_LICENSE_NAME,
            licenseUrl = APACHE_2_LICENSE_URL,
            modelArtifact =
                VlmModelArtifact(
                    fileName = "Qwen3.5-2B.Q4_K_M.gguf",
                    downloadUrl = "https://huggingface.co/mradermacher/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B.Q4_K_M.gguf",
                    sizeBytes = 1_270_808_896L,
                    sha256 = "d772079a853f3494be962e1bde20b4dbf1454c89d1da4c686cf701de19fc73f1",
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = "Qwen3.5-2B.mmproj-Q8_0.gguf",
                    downloadUrl = "https://huggingface.co/mradermacher/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B.mmproj-Q8_0.gguf",
                    sizeBytes = 364_664_384L,
                    sha256 = "526dbf85f350baf3a5107b1f14e629e94571c7cbab4277476fbdaaa8c4a31a64",
                ),
            recommendedMinRamGb = 6,
            estimatedInferenceRamGb = 2.8f,
            maxImageDimension = 1024,
            supportsThinking = true,
            enableThinkingPrefix = "<think>\n",
            disableThinkingPrefix = "<think>\n\n</think>\n\n",
            thinkingStopMarker = "</think>",
            maxThinkingTokens = 1024,
            samplingConfig = DEFAULT_SAMPLING_CONFIG,
        )

    val QWEN3_VL_2B_INSTRUCT_Q4_K_M =
        VlmModelSpec(
            id = "qwen3-vl-2b-instruct-q4_k_m",
            displayName = "Qwen3-VL-2B-Instruct (Q4_K_M)",
            subtitle = "Qwen Official · ~1.45 GiB · Non-thinking instruct VLM (Q8_0 mmproj)",
            licenseName = APACHE_2_LICENSE_NAME,
            licenseUrl = APACHE_2_LICENSE_URL,
            modelArtifact =
                VlmModelArtifact(
                    fileName = "Qwen3VL-2B-Instruct-Q4_K_M.gguf",
                    downloadUrl =
                        "https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/main/Qwen3VL-2B-Instruct-Q4_K_M.gguf",
                    sizeBytes = 1_107_409_952L,
                    sha256 = "089d75c52f4b7ffc56ba998ffc50aae89fcafc755f9e7208aacca281dca6c2ae",
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = "mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf",
                    downloadUrl =
                        "https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/main/mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf",
                    sizeBytes = 445_053_216L,
                    sha256 = "f9a68fabba69c3b81e153367b2c7521030b0fa8bb0de400c9599c8e6725f9c82",
                ),
            recommendedMinRamGb = 6,
            estimatedInferenceRamGb = 2.8f,
            maxImageDimension = 1024,
            disableThinkingPrefix = "",
            samplingConfig = DEFAULT_SAMPLING_CONFIG,
        )

    val MINICPM_V_4_7_1B_Q4_0 =
        VlmModelSpec(
            id = "minicpm-v-4.7-1b-q4_0",
            displayName = "MiniCPM-V 4.7-1B (Q4_0)",
            subtitle = "OpenBMB · ~1.63 GiB · High OCR accuracy with 16x compression (F16 mmproj)",
            licenseName = APACHE_2_LICENSE_NAME,
            licenseUrl = APACHE_2_LICENSE_URL,
            modelArtifact =
                VlmModelArtifact(
                    fileName = "MiniCPM-V-4_7-1B-Q4_0.gguf",
                    downloadUrl =
                        "https://huggingface.co/openbmb/MiniCPM-V-4.7-1B-gguf/resolve/main/MiniCPM-V-4_7-1B-Q4_0.gguf",
                    sizeBytes = 644_159_072L,
                    sha256 = "755d33456c739f84443dcf629a908c99dbf3747170db12ce1453f9b32bad4351",
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = "mmproj-model-f16.gguf",
                    downloadUrl =
                        "https://huggingface.co/openbmb/MiniCPM-V-4.7-1B-gguf/resolve/main/mmproj-model-f16.gguf",
                    sizeBytes = 1_110_117_984L,
                    sha256 = "fb9cc047a3cdad5317fd8433a4aeda2d22f00f02ca4bd93b34ad84165b25a900",
                ),
            recommendedMinRamGb = 6,
            estimatedInferenceRamGb = 2.7f,
            maxImageDimension = 1024,
            disableThinkingPrefix = "<think>\n\n</think>\n\n",
            samplingConfig = DEFAULT_SAMPLING_CONFIG,
        )

    val MINICPM_V_4_6_Q4_K_M =
        VlmModelSpec(
            id = "minicpm-v-4.6-q4_k_m",
            displayName = "MiniCPM-V 4.6 (Q4_K_M)",
            subtitle = "OpenBMB / ggml-org · ~1.17 GiB · Lighter MiniCPM-V with Q8_0 mmproj",
            licenseName = APACHE_2_LICENSE_NAME,
            licenseUrl = APACHE_2_LICENSE_URL,
            modelArtifact =
                VlmModelArtifact(
                    fileName = "MiniCPM-V-4.6-Q4_K_M.gguf",
                    downloadUrl =
                        "https://huggingface.co/ggml-org/MiniCPM-V-4.6-GGUF/resolve/main/MiniCPM-V-4.6-Q4_K_M.gguf",
                    sizeBytes = 529_101_536L,
                    sha256 = "b1a5aa76b5ef039c2e579272ea33d4bbed7e79b49bb3ff1efdb23316d6af5199",
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = "mmproj-MiniCPM-V-4.6-Q8_0.gguf",
                    downloadUrl =
                        "https://huggingface.co/ggml-org/MiniCPM-V-4.6-GGUF/resolve/main/mmproj-MiniCPM-V-4.6-Q8_0.gguf",
                    sizeBytes = 727_954_528L,
                    sha256 = "3d8249cdd0e1cb699644eb021fbcc04320aad89fa5dc9234ef94db0846556581",
                ),
            recommendedMinRamGb = 4,
            estimatedInferenceRamGb = 2.1f,
            maxImageDimension = 1024,
            disableThinkingPrefix = "<think>\n\n</think>\n\n",
            samplingConfig = DEFAULT_SAMPLING_CONFIG,
        )

    val INTERNVL3_5_1B_Q4_K_M =
        VlmModelSpec(
            id = "internvl3.5-1b-q4_k_m",
            displayName = "InternVL3.5-1B (Q4_K_M)",
            subtitle = "OpenGVLab · ~0.76 GiB · Compact Qwen3-based VLM (Q8_0 mmproj)",
            licenseName = APACHE_2_LICENSE_NAME,
            licenseUrl = APACHE_2_LICENSE_URL,
            modelArtifact =
                VlmModelArtifact(
                    fileName = "InternVL3_5-1B.Q4_K_M.gguf",
                    downloadUrl =
                        "https://huggingface.co/mradermacher/InternVL3_5-1B-GGUF/resolve/main/InternVL3_5-1B.Q4_K_M.gguf",
                    sizeBytes = 484_217_280L,
                    sha256 = "055480aca70a8ddd354659b6b226b59d694a26de2536fbc4edcc28e381b9ba07",
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = "InternVL3_5-1B.mmproj-Q8_0.gguf",
                    downloadUrl =
                        "https://huggingface.co/mradermacher/InternVL3_5-1B-GGUF/resolve/main/InternVL3_5-1B.mmproj-Q8_0.gguf",
                    sizeBytes = 334_591_584L,
                    sha256 = "c1b29646ca7fc5b36a41935101338a22f1252587816dccbc15fd7ed8e5d95ab4",
                ),
            recommendedMinRamGb = 4,
            estimatedInferenceRamGb = 1.7f,
            maxImageDimension = 896,
            disableThinkingPrefix = "",
            samplingConfig = DEFAULT_SAMPLING_CONFIG,
        )

    val INTERNVL3_5_2B_Q4_K_M =
        VlmModelSpec(
            id = "internvl3.5-2b-q4_k_m",
            displayName = "InternVL3.5-2B (Q4_K_M)",
            subtitle = "OpenGVLab · ~1.51 GiB · Higher accuracy 2B VLM (Q8_0 mmproj)",
            licenseName = APACHE_2_LICENSE_NAME,
            licenseUrl = APACHE_2_LICENSE_URL,
            modelArtifact =
                VlmModelArtifact(
                    fileName = "InternVL3_5-2B.Q4_K_M.gguf",
                    downloadUrl =
                        "https://huggingface.co/mradermacher/InternVL3_5-2B-GGUF/resolve/main/InternVL3_5-2B.Q4_K_M.gguf",
                    sizeBytes = 1_282_436_544L,
                    sha256 = "111c72e6fa5d3aa43f2360487017137b68514d3f5d9b930714370d9bb8a60f49",
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = "InternVL3_5-2B.mmproj-Q8_0.gguf",
                    downloadUrl =
                        "https://huggingface.co/mradermacher/InternVL3_5-2B-GGUF/resolve/main/InternVL3_5-2B.mmproj-Q8_0.gguf",
                    sizeBytes = 342_398_560L,
                    sha256 = "369f1877b5156dac873997900c6321a33e8a5536c05f9a5dfeee7c218f6c08eb",
                ),
            recommendedMinRamGb = 6,
            estimatedInferenceRamGb = 2.7f,
            maxImageDimension = 896,
            disableThinkingPrefix = "",
            samplingConfig = DEFAULT_SAMPLING_CONFIG,
        )

    val SMOLVLM2_500M_Q8_0 =
        VlmModelSpec(
            id = "smolvlm2-500m-q8_0",
            displayName = "SmolVLM2-500M (Q8_0)",
            subtitle = "HuggingFaceTB / ggml-org · ~0.51 GiB · Smallest download for low-RAM devices",
            licenseName = APACHE_2_LICENSE_NAME,
            licenseUrl = APACHE_2_LICENSE_URL,
            modelArtifact =
                VlmModelArtifact(
                    fileName = "SmolVLM2-500M-Video-Instruct-Q8_0.gguf",
                    downloadUrl =
                        "https://huggingface.co/ggml-org/SmolVLM2-500M-Video-Instruct-GGUF/resolve/main/SmolVLM2-500M-Video-Instruct-Q8_0.gguf",
                    sizeBytes = 436_808_704L,
                    sha256 = "6f67b8036b2469fcd71728702720c6b51aebd759b78137a8120733b4d66438bc",
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = "mmproj-SmolVLM2-500M-Video-Instruct-Q8_0.gguf",
                    downloadUrl =
                        "https://huggingface.co/ggml-org/SmolVLM2-500M-Video-Instruct-GGUF/resolve/main/mmproj-SmolVLM2-500M-Video-Instruct-Q8_0.gguf",
                    sizeBytes = 108_785_184L,
                    sha256 = "921dc7e259f308e5b027111fa185efcbf33db13f6e35749ddf7f5cdb60ef520b",
                ),
            recommendedMinRamGb = 4,
            estimatedInferenceRamGb = 1.2f,
            maxImageDimension = 1024,
            disableThinkingPrefix = "",
            samplingConfig = DEFAULT_SAMPLING_CONFIG,
        )

    val allModels: List<VlmModelSpec> =
        listOf(
            LFM3_VL_2B_QAD_Q4_0,
            QWEN3_5_0_8B_Q4_0,
            QWEN3_5_2B_Q4_K_M,
            QWEN3_VL_2B_INSTRUCT_Q4_K_M,
            MINICPM_V_4_7_1B_Q4_0,
            MINICPM_V_4_6_Q4_K_M,
            INTERNVL3_5_1B_Q4_K_M,
            INTERNVL3_5_2B_Q4_K_M,
            SMOLVLM2_500M_Q8_0,
        )

    val retiredModelIds: Set<String> =
        setOf(
            "lfm2.5-vl-1.6b-q4_0",
        )

    fun findById(
        id: String?,
        additionalModels: List<VlmModelSpec> = emptyList(),
    ): VlmModelSpec =
        allModels.firstOrNull { it.id == id }
            ?: additionalModels.firstOrNull { it.id == id }
            ?: LFM3_VL_2B_QAD_Q4_0
}
