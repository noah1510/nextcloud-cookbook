package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

object VlmLocalTokenLimits {
    const val MIN_OUTPUT_TOKENS = 256
    const val DEFAULT_OUTPUT_TOKENS = 1024
    const val MAX_OUTPUT_TOKENS = 8192
    val OUTPUT_PRESETS: List<Int> = listOf(1024, 2048, 4096)

    const val MIN_THINKING_TOKENS = 128
    const val DEFAULT_THINKING_TOKENS = 1024
    const val MAX_THINKING_TOKENS = 8192
    val THINKING_PRESETS: List<Int> = listOf(512, 1024, 2048, 4096)

    fun clampOutputTokens(value: Int): Int = value.coerceIn(MIN_OUTPUT_TOKENS, MAX_OUTPUT_TOKENS)

    fun clampThinkingTokens(value: Int): Int = value.coerceIn(MIN_THINKING_TOKENS, MAX_THINKING_TOKENS)

    fun parseOutputTokens(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf { it in MIN_OUTPUT_TOKENS..MAX_OUTPUT_TOKENS }

    fun parseThinkingTokens(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf { it in MIN_THINKING_TOKENS..MAX_THINKING_TOKENS }
}

enum class VlmThinkingEffort(
    val apiValue: String,
) {
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
    ;

    companion object {
        fun fromStorageValue(raw: String?): VlmThinkingEffort =
            entries.firstOrNull { it.apiValue.equals(raw?.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

data class VlmThinkingConfig(
    val enabled: Boolean = false,
    val effort: VlmThinkingEffort = VlmThinkingEffort.MEDIUM,
    val maxThinkingTokens: Int = VlmLocalTokenLimits.DEFAULT_THINKING_TOKENS,
)
