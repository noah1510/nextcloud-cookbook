package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalBenchmarkTimingsUnitTest {
    @Test
    fun `computes tokens per second and area-scaled estimate`() {
        val timings =
            LocalBenchmarkTimings(
                modelLoadMs = 5_000L,
                imageEncodeMs = 2_000L,
                generationMs = 4_000L,
                tokensGenerated = 40,
                benchmarkImageDimension = 512,
                targetImageDimension = 1024,
                expectedRecipeTokens = 450,
            )

        assertEquals(10.0, timings.tokensPerSecond, 0.0001)
        assertTrue(timings.isUsable)
        assertEquals(8_000.0, timings.estimatedImageEncodeMs, 0.0001)
        assertEquals(45_000.0, timings.estimatedExtractionMs, 0.0001)
        assertEquals(58_000.0, timings.estimatedTotalMs, 0.0001)
        assertEquals(58.0, timings.estimatedTotalSeconds, 0.0001)
    }

    @Test
    fun `does not scale below benchmark image size`() {
        val timings =
            LocalBenchmarkTimings(
                modelLoadMs = 1_000L,
                imageEncodeMs = 500L,
                generationMs = 1_000L,
                tokensGenerated = 10,
                benchmarkImageDimension = 1024,
                targetImageDimension = 512,
                expectedRecipeTokens = 100,
            )
        assertEquals(500.0, timings.estimatedImageEncodeMs, 0.0001)
        assertEquals(10_000.0, timings.estimatedExtractionMs, 0.0001)
    }

    @Test
    fun `is unusable when no tokens were generated`() {
        val timings =
            LocalBenchmarkTimings(
                modelLoadMs = 2_000L,
                imageEncodeMs = 500L,
                generationMs = 0L,
                tokensGenerated = 0,
                benchmarkImageDimension = 512,
                targetImageDimension = 1024,
            )
        assertFalse(timings.isUsable)
        assertEquals(0.0, timings.tokensPerSecond, 0.0001)
        assertEquals(0.0, timings.estimatedExtractionMs, 0.0001)
    }
}
