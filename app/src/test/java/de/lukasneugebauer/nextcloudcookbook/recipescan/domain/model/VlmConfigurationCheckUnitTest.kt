package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import de.lukasneugebauer.nextcloudcookbook.core.util.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VlmConfigurationCheckUnitTest {
    @Test
    fun `markCancelled marks running and pending checks as skipped while keeping finished checks`() {
        val cancelledDetail = UiText.DynamicString("Test cancelled.")
        val checks =
            listOf(
                VlmCheckResult(
                    id = VlmCheckId.LocalRuntime,
                    status = VlmCheckStatus.Passed,
                    detail = UiText.DynamicString("OK"),
                ),
                VlmCheckResult(
                    id = VlmCheckId.LocalModelInstalled,
                    status = VlmCheckStatus.Warning,
                    detail = UiText.DynamicString("Slow"),
                    remediation = UiText.DynamicString("Pick smaller model"),
                ),
                VlmCheckResult(
                    id = VlmCheckId.LocalModelLoad,
                    status = VlmCheckStatus.Running,
                    detail = UiText.DynamicString("42%"),
                    remediation = UiText.DynamicString("temp"),
                ),
                VlmCheckResult(
                    id = VlmCheckId.LocalInferenceDevice,
                    status = VlmCheckStatus.Pending,
                ),
                VlmCheckResult(
                    id = VlmCheckId.LocalPerformance,
                    status = VlmCheckStatus.Failed,
                    detail = UiText.DynamicString("Error"),
                ),
            )

        val cancelled = VlmConfigurationCheckCatalog.markCancelled(checks, cancelledDetail)

        assertEquals(VlmCheckStatus.Passed, cancelled[0].status)
        assertEquals(UiText.DynamicString("OK"), cancelled[0].detail)

        assertEquals(VlmCheckStatus.Warning, cancelled[1].status)
        assertEquals(UiText.DynamicString("Pick smaller model"), cancelled[1].remediation)

        assertEquals(VlmCheckStatus.Skipped, cancelled[2].status)
        assertEquals(cancelledDetail, cancelled[2].detail)
        assertNull(cancelled[2].remediation)

        assertEquals(VlmCheckStatus.Skipped, cancelled[3].status)
        assertEquals(cancelledDetail, cancelled[3].detail)
        assertNull(cancelled[3].remediation)

        assertEquals(VlmCheckStatus.Failed, cancelled[4].status)
        assertEquals(UiText.DynamicString("Error"), cancelled[4].detail)
    }
}
