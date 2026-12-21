package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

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
)
