package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomVlmModelUnitTest {
    @Test
    fun `validateUrlInput accepts valid URLs with optional SHA-256 and defaults`() {
        assertNull(
            CustomVlmModelHelper.validateUrlInput(
                displayName = "My Local VLM",
                modelUrl = "https://huggingface.co/org/repo/resolve/main/model-Q4_0.gguf",
                mmprojUrl = "https://huggingface.co/org/repo/resolve/main/mmproj-Q8_0.gguf",
                modelSha256 = "",
                mmprojSha256 = "a".repeat(64),
                maxImageDimensionInput = "1024",
            ),
        )
        assertNull(
            CustomVlmModelHelper.validateUrlInput(
                displayName = "Default Dimension",
                modelUrl = "http://192.168.1.5:8000/model.gguf",
                mmprojUrl = "http://192.168.1.5:8000/mmproj.gguf",
                maxImageDimensionInput = "",
            ),
        )
    }

    @Test
    fun `validateUrlInput rejects invalid inputs with specific errors`() {
        assertEquals(
            CustomVlmValidationError.DISPLAY_NAME_REQUIRED,
            CustomVlmModelHelper.validateUrlInput(
                displayName = "   ",
                modelUrl = "https://example.com/a.gguf",
                mmprojUrl = "https://example.com/b.gguf",
            ),
        )
        assertEquals(
            CustomVlmValidationError.MODEL_URL_INVALID,
            CustomVlmModelHelper.validateUrlInput(
                displayName = "Test",
                modelUrl = "ftp://example.com/a.gguf",
                mmprojUrl = "https://example.com/b.gguf",
            ),
        )
        assertEquals(
            CustomVlmValidationError.MMPROJ_URL_INVALID,
            CustomVlmModelHelper.validateUrlInput(
                displayName = "Test",
                modelUrl = "https://example.com/a.gguf",
                mmprojUrl = "not-a-url",
            ),
        )
        assertEquals(
            CustomVlmValidationError.MODEL_SHA256_INVALID,
            CustomVlmModelHelper.validateUrlInput(
                displayName = "Test",
                modelUrl = "https://example.com/a.gguf",
                mmprojUrl = "https://example.com/b.gguf",
                modelSha256 = "short-hash",
            ),
        )
        assertEquals(
            CustomVlmValidationError.MMPROJ_SHA256_INVALID,
            CustomVlmModelHelper.validateUrlInput(
                displayName = "Test",
                modelUrl = "https://example.com/a.gguf",
                mmprojUrl = "https://example.com/b.gguf",
                mmprojSha256 = "g".repeat(64),
            ),
        )
        assertEquals(
            CustomVlmValidationError.MAX_IMAGE_DIMENSION_INVALID,
            CustomVlmModelHelper.validateUrlInput(
                displayName = "Test",
                modelUrl = "https://example.com/a.gguf",
                mmprojUrl = "https://example.com/b.gguf",
                maxImageDimensionInput = "128",
            ),
        )
    }

    @Test
    fun `validateLocalFilesInput checks name, both files, and image dimension`() {
        assertNull(
            CustomVlmModelHelper.validateLocalFilesInput(
                displayName = "Imported VLM",
                hasModelFile = true,
                hasMmprojFile = true,
                maxImageDimensionInput = "768",
            ),
        )
        assertEquals(
            CustomVlmValidationError.MODEL_FILE_REQUIRED,
            CustomVlmModelHelper.validateLocalFilesInput(
                displayName = "Imported VLM",
                hasModelFile = false,
                hasMmprojFile = true,
            ),
        )
        assertEquals(
            CustomVlmValidationError.MMPROJ_FILE_REQUIRED,
            CustomVlmModelHelper.validateLocalFilesInput(
                displayName = "Imported VLM",
                hasModelFile = true,
                hasMmprojFile = false,
            ),
        )
    }

    @Test
    fun `encodeRecords and decodeRecords round-trip custom models and ignore invalid JSON`() {
        val records =
            listOf(
                CustomVlmModelRecord(
                    id = "custom-qwen-1234abcd",
                    displayName = "My Qwen Custom",
                    modelFileName = "qwen-custom.gguf",
                    modelDownloadUrl = "https://example.com/qwen-custom.gguf",
                    modelSha256 = "0".repeat(64),
                    mmprojFileName = "mmproj-qwen.gguf",
                    mmprojDownloadUrl = "https://example.com/mmproj-qwen.gguf",
                    mmprojSha256 = "",
                    maxImageDimension = 896,
                    disableThinkingPrefix = "<think></think>",
                    sourceType = CustomVlmSourceType.URL,
                ),
                CustomVlmModelRecord(
                    id = "custom-local-5678efgh",
                    displayName = "Local Imported",
                    modelFileName = "local-model.gguf",
                    mmprojFileName = "local-mmproj.gguf",
                    maxImageDimension = 1024,
                    disableThinkingPrefix = "",
                    sourceType = CustomVlmSourceType.LOCAL_FILE,
                ),
            )

        val json = CustomVlmModelHelper.encodeRecords(records)
        val decoded = CustomVlmModelHelper.decodeRecords(json)
        assertEquals(records, decoded)

        assertTrue(CustomVlmModelHelper.decodeRecords("").isEmpty())
        assertTrue(CustomVlmModelHelper.decodeRecords("not valid json").isEmpty())

        val urlSpec = decoded[0].toModelSpec()
        assertTrue(urlSpec.isCustom)
        assertTrue(urlSpec.hasDownloadUrls)
        assertEquals(896, urlSpec.maxImageDimension)
        assertEquals("<think></think>", urlSpec.disableThinkingPrefix)

        val localSpec = decoded[1].toModelSpec()
        assertTrue(localSpec.isCustom)
        assertFalse(localSpec.hasDownloadUrls)
        assertEquals(localSpec, VlmModelCatalog.findById(localSpec.id, listOf(urlSpec, localSpec)))
    }

    @Test
    fun `file name helpers sanitize paths and avoid model-mmproj collisions`() {
        assertEquals(
            "Qwen3.5-0.8B-Q4_0.gguf",
            CustomVlmModelHelper.deriveFileNameFromUrl(
                "https://huggingface.co/ggml-org/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_0.gguf?download=true",
                "model.gguf",
            ),
        )
        val (modelName, mmprojName) =
            CustomVlmModelHelper.ensureDistinctArtifactNames("weights.gguf", "weights.gguf")
        assertNotEquals(modelName, mmprojName)
        assertTrue(modelName.endsWith(".gguf"))
        assertTrue(mmprojName.endsWith(".gguf"))

        assertEquals(
            "MyModel-Q4_0",
            CustomVlmModelHelper.suggestDisplayNameFromFileName("MyModel-Q4_0.gguf"),
        )
        val id1 = CustomVlmModelHelper.generateCustomId("My Cool Model!")
        val id2 = CustomVlmModelHelper.generateCustomId("My Cool Model!", setOf(id1))
        assertTrue(id1.startsWith(CustomVlmModelRecord.CUSTOM_ID_PREFIX))
        assertNotEquals(id1, id2)
    }
}
