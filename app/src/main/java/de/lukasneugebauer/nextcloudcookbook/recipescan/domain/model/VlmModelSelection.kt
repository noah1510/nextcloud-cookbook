package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

sealed interface VlmModelSelection {
    val displayName: String

    val isLocal: Boolean

    data class Local(
        val spec: VlmModelSpec,
        val thinkingConfig: VlmThinkingConfig = VlmThinkingConfig(),
        val maxOutputTokens: Int = VlmLocalTokenLimits.DEFAULT_OUTPUT_TOKENS,
    ) : VlmModelSelection {
        override val displayName: String
            get() = spec.displayName

        override val isLocal: Boolean
            get() = true
    }

    data class OpenAiCompatible(
        val config: OpenAiCompatibleConfig,
    ) : VlmModelSelection {
        override val displayName: String
            get() = config.modelId

        override val isLocal: Boolean
            get() = false
    }
}
