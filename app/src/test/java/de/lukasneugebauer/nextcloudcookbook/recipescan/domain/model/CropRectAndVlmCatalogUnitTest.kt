package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import de.lukasneugebauer.nextcloudcookbook.recipescan.data.LlamaVlmRecipeExtractor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeJsonGrammar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertEquals(9, VlmModelCatalog.allModels.size)
        assertEquals(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0, VlmModelCatalog.allModels.first())
        assertEquals(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0, VlmModelCatalog.findById(null))
        assertEquals(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0, VlmModelCatalog.findById("unknown-id"))
        assertEquals(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0, VlmModelCatalog.findById("lfm2.5-vl-1.6b-q4_0"))
        assertEquals(VlmModelCatalog.QWEN3_5_0_8B_Q4_0, VlmModelCatalog.findById("qwen3.5-0.8b-q4_0"))
        assertEquals(VlmModelCatalog.MINICPM_V_4_7_1B_Q4_0, VlmModelCatalog.findById("minicpm-v-4.7-1b-q4_0"))
        assertEquals(VlmModelCatalog.SMOLVLM2_500M_Q8_0, VlmModelCatalog.findById("smolvlm2-500m-q8_0"))
        assertTrue("lfm2.5-vl-1.6b-q4_0" in VlmModelCatalog.retiredModelIds)
        assertTrue(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0.supportsThinking)
        assertFalse(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0.supportsThinkingEffort)
        assertEquals("<think>", VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0.enableThinkingPrefix)
        assertEquals("<think></think>", VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0.disableThinkingPrefix)
        assertEquals("</think>", VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0.thinkingStopMarker)
        assertTrue(VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0.maxThinkingTokens > 0)

        val uniqueIds = VlmModelCatalog.allModels.map { it.id }.toSet()
        assertEquals("Catalog IDs must be unique", VlmModelCatalog.allModels.size, uniqueIds.size)

        val sha256Regex = Regex("^[0-9a-f]{64}$")
        VlmModelCatalog.allModels.forEach { spec ->
            assertFalse(spec.isCustom)
            assertTrue(spec.hasDownloadUrls)
            assertTrue(spec.totalSizeBytes > 0L)
            assertTrue(spec.licenseUrl.startsWith("https://"))
            assertEquals(2, spec.artifacts.size)
            spec.artifacts.forEach { artifact ->
                assertTrue(
                    "Unexpected URL for ${artifact.fileName}: ${artifact.downloadUrl}",
                    artifact.downloadUrl.startsWith("https://huggingface.co/") &&
                        artifact.downloadUrl.contains("/resolve/main/"),
                )
                assertTrue(artifact.fileName.endsWith(".gguf"))
                assertTrue(artifact.sizeBytes > 0L)
                assertTrue("Invalid SHA-256 for ${artifact.fileName}", sha256Regex.matches(artifact.sha256))
            }
        }

        // Thinking prefixes only set on models that use thinking templates
        assertEquals("<think></think>", VlmModelCatalog.LFM3_VL_2B_QAD_Q4_0.disableThinkingPrefix)
        assertEquals("<think>\n\n</think>\n\n", VlmModelCatalog.QWEN3_5_0_8B_Q4_0.disableThinkingPrefix)
        assertEquals("<think>\n\n</think>\n\n", VlmModelCatalog.QWEN3_5_2B_Q4_K_M.disableThinkingPrefix)
        assertEquals("", VlmModelCatalog.QWEN3_VL_2B_INSTRUCT_Q4_K_M.disableThinkingPrefix)
        assertEquals("<think>\n\n</think>\n\n", VlmModelCatalog.MINICPM_V_4_7_1B_Q4_0.disableThinkingPrefix)
        assertEquals("<think>\n\n</think>\n\n", VlmModelCatalog.MINICPM_V_4_6_Q4_K_M.disableThinkingPrefix)
        assertEquals("", VlmModelCatalog.INTERNVL3_5_1B_Q4_K_M.disableThinkingPrefix)
        assertEquals("", VlmModelCatalog.INTERNVL3_5_2B_Q4_K_M.disableThinkingPrefix)
        assertEquals("", VlmModelCatalog.SMOLVLM2_500M_Q8_0.disableThinkingPrefix)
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
    fun `recipe GBNF grammar defines root rule and schema keys in extraction order`() {
        val grammar = RecipeJsonGrammar.GBNF
        assertTrue(grammar.contains("root ::="))
        val positions =
            RecipeJsonGrammar.FIELD_ORDER.map { field ->
                val index = grammar.indexOf("\\\"$field\\\"")
                assertTrue("Grammar missing field '$field'", index >= 0)
                index
            }
        assertEquals("GBNF key order must match FIELD_ORDER", positions.sorted(), positions)
        assertTrue(
            RecipeJsonGrammar.FIELD_ORDER.indexOf("instructions") <
                RecipeJsonGrammar.FIELD_ORDER.indexOf("description"),
        )
        assertTrue(
            RecipeJsonGrammar.FIELD_ORDER.indexOf("ingredients") <
                RecipeJsonGrammar.FIELD_ORDER.indexOf("tools"),
        )
        assertTrue(
            RecipeJsonGrammar.FIELD_ORDER.indexOf("keywords") <
                RecipeJsonGrammar.FIELD_ORDER.indexOf("category"),
        )

        // Every non-empty line must be a valid single-line GBNF rule (llama.cpp's GBNF parser
        // terminates top-level rules at newlines outside parentheses and rejects stray lines).
        val ruleDefRegex = Regex("^([a-zA-Z0-9-]+)\\s*::=\\s*(.+)$")
        val definedRules = linkedMapOf<String, String>()
        grammar
            .lineSequence()
            .filter { it.isNotBlank() }
            .forEach { line ->
                val match = ruleDefRegex.matchEntire(line)
                assertTrue("Invalid top-level GBNF rule line: $line", match != null)
                definedRules[match!!.groupValues[1]] = match.groupValues[2]
            }

        assertTrue("root" in definedRules)
        assertTrue("ws" in definedRules)
        assertTrue(definedRules.getValue("root").endsWith("\"}\""))
        assertFalse(
            "ws rule must be bounded to avoid infinite whitespace loops",
            definedRules.getValue("ws").contains("*") || definedRules.getValue("ws").contains("+"),
        )

        // All non-terminal rule references outside quoted literals and char classes must be defined.
        val tokenOutsideLiterals = Regex("\"([^\"\\\\]|\\\\.)*\"|\\[([^\\]\\\\]|\\\\.)*]")
        val identifierRegex = Regex("\\b[a-zA-Z][a-zA-Z0-9-]*\\b")
        definedRules.forEach { (ruleName, body) ->
            val stripped = tokenOutsideLiterals.replace(body, " ")
            identifierRegex.findAll(stripped).forEach { ref ->
                assertTrue(
                    "Rule '$ruleName' references undefined rule '${ref.value}'",
                    ref.value in definedRules,
                )
            }
        }
    }

    @Test
    fun `local token limits clamp, parse, and scale llama context window safely`() {
        assertEquals(VlmLocalTokenLimits.MIN_OUTPUT_TOKENS, VlmLocalTokenLimits.clampOutputTokens(10))
        assertEquals(VlmLocalTokenLimits.MAX_OUTPUT_TOKENS, VlmLocalTokenLimits.clampOutputTokens(99_999))
        assertEquals(2048, VlmLocalTokenLimits.parseOutputTokens("2048"))
        assertNull(VlmLocalTokenLimits.parseOutputTokens("100"))
        assertNull(VlmLocalTokenLimits.parseOutputTokens("abc"))

        assertEquals(VlmLocalTokenLimits.MIN_THINKING_TOKENS, VlmLocalTokenLimits.clampThinkingTokens(0))
        assertEquals(VlmLocalTokenLimits.MAX_THINKING_TOKENS, VlmLocalTokenLimits.clampThinkingTokens(20_000))
        assertEquals(4096, VlmLocalTokenLimits.parseThinkingTokens("4096"))
        assertNull(VlmLocalTokenLimits.parseThinkingTokens("64"))

        assertEquals(4096, LlamaVlmRecipeExtractor.computeContextTokens(maxOutputTokens = 1024, maxThinkingTokens = 0))
        assertEquals(4096, LlamaVlmRecipeExtractor.computeContextTokens(maxOutputTokens = 1024, maxThinkingTokens = 1024))
        assertEquals(6144, LlamaVlmRecipeExtractor.computeContextTokens(maxOutputTokens = 2048, maxThinkingTokens = 2048))
        assertEquals(16384, LlamaVlmRecipeExtractor.computeContextTokens(maxOutputTokens = 8192, maxThinkingTokens = 8192))
    }

    @Test
    fun `user prompt includes explicit field descriptions, language lock, and optional existing categories`() {
        val defaultPrompt = RecipeJsonGrammar.USER_PROMPT
        RecipeJsonGrammar.FIELD_ORDER.forEach { field ->
            assertTrue("Prompt missing field '$field'", defaultPrompt.contains("- $field ("))
        }
        assertTrue(RecipeJsonGrammar.SYSTEM_PROMPT.contains("never translate into English"))
        assertTrue(defaultPrompt.contains("Never copy or repeat preparation instructions"))
        assertTrue(defaultPrompt.contains("Never include ingredients, dough, or food items"))
        assertTrue(defaultPrompt.contains("Do not list individual ingredients here"))
        assertTrue(defaultPrompt.contains("never in English unless the recipe itself is in English"))
        assertTrue(defaultPrompt.contains("put the quantity before the name"))
        assertTrue(defaultPrompt.contains("Commas and semicolons are only examples"))
        assertTrue(defaultPrompt.contains("Split a printed text block at sentence boundaries"))
        assertFalse(defaultPrompt.contains("cookies, Christmas"))
        assertFalse(defaultPrompt.contains("salad, drink"))
        assertFalse(defaultPrompt.contains("liquid ingredient"))
        assertFalse(defaultPrompt.contains("occasion"))

        val withCategories =
            RecipeJsonGrammar.buildUserPrompt(listOf("  Backen ", "Suppen", "Backen", ""))
        assertTrue(withCategories.contains("Backen, Suppen"))
        assertTrue(withCategories.contains("only reuse one if it genuinely matches"))
    }
}
