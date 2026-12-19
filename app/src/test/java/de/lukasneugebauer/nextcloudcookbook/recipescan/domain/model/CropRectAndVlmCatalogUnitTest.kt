package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeJsonGrammar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CropRectAndVlmCatalogUnitTest {
    @Test
    fun `crop rect normalizes out-of-range coordinates and computes pixel bounds`() {
        val raw = CropRect(left = -0.2f, top = 0.25f, right = 0.5f, bottom = 1.4f)
        val normalized = raw.normalized()

        assertEquals(0f, normalized.left, 0.0001f)
        assertEquals(0.25f, normalized.top, 0.0001f)
        assertEquals(0.5f, normalized.right, 0.0001f)
        assertEquals(1f, normalized.bottom, 0.0001f)
        assertFalse(normalized.isFullImage())

        val bounds = normalized.toPixelBounds(imageWidth = 1000, imageHeight = 800)
        assertEquals(0, bounds.x)
        assertEquals(200, bounds.y)
        assertEquals(500, bounds.width)
        assertEquals(600, bounds.height)
    }

    @Test
    fun `crop rect enforces minimum span when inverted`() {
        val inverted = CropRect(left = 0.8f, top = 0.9f, right = 0.2f, bottom = 0.1f).normalized()
        assertTrue(inverted.right - inverted.left >= CropRect.MIN_SPAN - 0.0001f)
        assertTrue(inverted.bottom - inverted.top >= CropRect.MIN_SPAN - 0.0001f)
        assertTrue(CropRect.FULL.isFullImage())
    }

    @Test
    fun `model catalog contains valid official Hugging Face GGUF and mmproj artifacts`() {
        assertTrue(VlmModelCatalog.allModels.isNotEmpty())
        assertEquals(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0, VlmModelCatalog.findById(null))
        assertEquals(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0, VlmModelCatalog.findById("unknown-id"))

        val sha256Regex = Regex("^[0-9a-f]{64}$")
        VlmModelCatalog.allModels.forEach { spec ->
            assertTrue(spec.totalSizeBytes > 0L)
            assertEquals(2, spec.artifacts.size)
            spec.artifacts.forEach { artifact ->
                assertTrue(artifact.downloadUrl.startsWith("https://huggingface.co/LiquidAI/"))
                assertTrue(artifact.fileName.endsWith(".gguf"))
                assertTrue(artifact.sizeBytes > 0L)
                assertTrue("Invalid SHA-256 for ${artifact.fileName}", sha256Regex.matches(artifact.sha256))
            }
        }
    }

    @Test
    fun `download progress and device readiness thresholds behave as expected`() {
        val downloading =
            VlmModelDownloadState.Downloading(
                modelId = VlmModelCatalog.DEFAULT_MODEL_ID,
                bytesDownloaded = 626_323_760L,
                totalBytes = 1_252_647_520L,
                currentFileName = "LFM3-VL-2B-QAD-Q4_0.gguf",
                currentFileIndex = 1,
                totalFiles = 2,
            )
        assertEquals(0.5f, downloading.progress, 0.001f)

        val lowEndDevice =
            DeviceCapabilityInfo(
                totalRamBytes = 3L * 1024L * 1024L * 1024L,
                availableRamBytes = 1L * 1024L * 1024L * 1024L,
                availableStorageBytes = 500L * 1024L * 1024L,
                supportedAbis = listOf("arm64-v8a"),
                isArm64Supported = true,
                isNativeLibraryAvailable = false,
            )
        assertFalse(lowEndDevice.hasRecommendedRamFor(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0))
        assertFalse(lowEndDevice.hasSufficientStorageFor(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0))

        val capableDevice =
            lowEndDevice.copy(
                totalRamBytes = 8L * 1024L * 1024L * 1024L,
                availableStorageBytes = 4L * 1024L * 1024L * 1024L,
                isNativeLibraryAvailable = true,
            )
        assertTrue(capableDevice.hasRecommendedRamFor(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0))
        assertTrue(capableDevice.hasSufficientStorageFor(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0))
    }

    @Test
    fun `recipe GBNF grammar defines root rule and all schema keys`() {
        val grammar = RecipeJsonGrammar.GBNF
        assertTrue(grammar.contains("root ::="))
        listOf(
            "name",
            "description",
            "servings",
            "prepTimeMinutes",
            "cookTimeMinutes",
            "totalTimeMinutes",
            "category",
            "keywords",
            "tools",
            "ingredients",
            "instructions",
        ).forEach { field ->
            assertTrue("Grammar missing field '$field'", grammar.contains("\\\"$field\\\""))
        }
    }
}
