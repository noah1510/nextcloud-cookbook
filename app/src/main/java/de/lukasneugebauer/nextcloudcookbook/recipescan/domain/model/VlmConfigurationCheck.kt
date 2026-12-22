package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import de.lukasneugebauer.nextcloudcookbook.core.util.UiText

enum class VlmCheckStatus {
    Pending,
    Running,
    Passed,
    Warning,
    Failed,
    Skipped,
}

enum class VlmCheckId {
    OpenAiUrl,
    OpenAiEndpoint,
    OpenAiModel,
    OpenAiApiKey,
    OpenAiVision,
    LocalRuntime,
    LocalModelInstalled,
    LocalModelLoad,
    LocalInferenceDevice,
    LocalPerformance,
}

data class VlmCheckResult(
    val id: VlmCheckId,
    val status: VlmCheckStatus = VlmCheckStatus.Pending,
    val detail: UiText? = null,
    val remediation: UiText? = null,
)

data class VlmConfigurationTestState(
    val isRunning: Boolean = false,
    val isCancelling: Boolean = false,
    val checks: List<VlmCheckResult> = emptyList(),
)

object VlmConfigurationCheckCatalog {
    val openAiChecks: List<VlmCheckId> =
        listOf(
            VlmCheckId.OpenAiUrl,
            VlmCheckId.OpenAiEndpoint,
            VlmCheckId.OpenAiModel,
            VlmCheckId.OpenAiApiKey,
            VlmCheckId.OpenAiVision,
        )

    val localChecks: List<VlmCheckId> =
        listOf(
            VlmCheckId.LocalRuntime,
            VlmCheckId.LocalModelInstalled,
            VlmCheckId.LocalModelLoad,
            VlmCheckId.LocalInferenceDevice,
            VlmCheckId.LocalPerformance,
        )

    fun pending(ids: List<VlmCheckId>): List<VlmCheckResult> = ids.map { VlmCheckResult(id = it) }

    fun markCancelled(
        checks: List<VlmCheckResult>,
        cancelledDetail: UiText,
    ): List<VlmCheckResult> =
        checks.map { result ->
            if (result.status == VlmCheckStatus.Running || result.status == VlmCheckStatus.Pending) {
                result.copy(
                    status = VlmCheckStatus.Skipped,
                    detail = cancelledDetail,
                    remediation = null,
                )
            } else {
                result
            }
        }
}
