package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.net.URI
import java.util.Locale
import java.util.UUID

enum class CustomVlmSourceType {
    URL,
    LOCAL_FILE,
}

data class CustomVlmModelRecord(
    val id: String,
    val displayName: String,
    val modelFileName: String,
    val modelDownloadUrl: String = "",
    val modelSha256: String = "",
    val mmprojFileName: String,
    val mmprojDownloadUrl: String = "",
    val mmprojSha256: String = "",
    val maxImageDimension: Int = DEFAULT_MAX_IMAGE_DIMENSION,
    val disableThinkingPrefix: String = "",
    val recommendedMinRamGb: Int = DEFAULT_RECOMMENDED_MIN_RAM_GB,
    val sourceType: CustomVlmSourceType = CustomVlmSourceType.URL,
) {
    fun toModelSpec(): VlmModelSpec {
        val subtitle =
            when (sourceType) {
                CustomVlmSourceType.URL -> "Custom model · URL download · $modelFileName"
                CustomVlmSourceType.LOCAL_FILE -> "Custom model · Imported file · $modelFileName"
            }
        return VlmModelSpec(
            id = id,
            displayName = displayName,
            subtitle = subtitle,
            licenseName = "Custom",
            licenseUrl = "",
            modelArtifact =
                VlmModelArtifact(
                    fileName = modelFileName,
                    downloadUrl = modelDownloadUrl,
                    sizeBytes = 0L,
                    sha256 = modelSha256,
                ),
            mmprojArtifact =
                VlmModelArtifact(
                    fileName = mmprojFileName,
                    downloadUrl = mmprojDownloadUrl,
                    sizeBytes = 0L,
                    sha256 = mmprojSha256,
                ),
            recommendedMinRamGb = recommendedMinRamGb.coerceIn(MIN_RAM_GB, MAX_RAM_GB),
            estimatedInferenceRamGb = recommendedMinRamGb.coerceIn(MIN_RAM_GB, MAX_RAM_GB) * 0.45f,
            maxImageDimension = maxImageDimension.coerceIn(MIN_IMAGE_DIMENSION, MAX_IMAGE_DIMENSION),
            disableThinkingPrefix = disableThinkingPrefix,
            samplingConfig = VlmModelCatalog.DEFAULT_SAMPLING_CONFIG,
            isRecommended = false,
            isCustom = true,
        )
    }

    companion object {
        const val CUSTOM_ID_PREFIX = "custom-"
        const val DEFAULT_MAX_IMAGE_DIMENSION = 1024
        const val MIN_IMAGE_DIMENSION = 256
        const val MAX_IMAGE_DIMENSION = 2048
        const val DEFAULT_RECOMMENDED_MIN_RAM_GB = 4
        const val MIN_RAM_GB = 2
        const val MAX_RAM_GB = 32
    }
}

enum class CustomVlmValidationError {
    DISPLAY_NAME_REQUIRED,
    MODEL_URL_INVALID,
    MMPROJ_URL_INVALID,
    MODEL_FILE_REQUIRED,
    MMPROJ_FILE_REQUIRED,
    MODEL_SHA256_INVALID,
    MMPROJ_SHA256_INVALID,
    MAX_IMAGE_DIMENSION_INVALID,
}

object CustomVlmModelHelper {
    private val sha256Regex = Regex("^[0-9a-fA-F]{64}$")
    private val unsafeFileNameChars = Regex("[^a-zA-Z0-9._-]")
    private val gson = Gson()
    private val recordListType = object : TypeToken<List<CustomVlmModelRecord>>() {}.type

    fun isValidDownloadUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun isValidOptionalSha256(rawSha256: String): Boolean {
        val trimmed = rawSha256.trim()
        return trimmed.isEmpty() || sha256Regex.matches(trimmed)
    }

    fun parseMaxImageDimension(raw: String): Int? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return CustomVlmModelRecord.DEFAULT_MAX_IMAGE_DIMENSION
        val parsed = trimmed.toIntOrNull() ?: return null
        return if (parsed in CustomVlmModelRecord.MIN_IMAGE_DIMENSION..CustomVlmModelRecord.MAX_IMAGE_DIMENSION) {
            parsed
        } else {
            null
        }
    }

    fun validateUrlInput(
        displayName: String,
        modelUrl: String,
        mmprojUrl: String,
        modelSha256: String = "",
        mmprojSha256: String = "",
        maxImageDimensionInput: String = "",
    ): CustomVlmValidationError? =
        when {
            displayName.trim().isEmpty() -> CustomVlmValidationError.DISPLAY_NAME_REQUIRED
            !isValidDownloadUrl(modelUrl) -> CustomVlmValidationError.MODEL_URL_INVALID
            !isValidDownloadUrl(mmprojUrl) -> CustomVlmValidationError.MMPROJ_URL_INVALID
            !isValidOptionalSha256(modelSha256) -> CustomVlmValidationError.MODEL_SHA256_INVALID
            !isValidOptionalSha256(mmprojSha256) -> CustomVlmValidationError.MMPROJ_SHA256_INVALID
            parseMaxImageDimension(maxImageDimensionInput) == null -> CustomVlmValidationError.MAX_IMAGE_DIMENSION_INVALID
            else -> null
        }

    fun validateLocalFilesInput(
        displayName: String,
        hasModelFile: Boolean,
        hasMmprojFile: Boolean,
        maxImageDimensionInput: String = "",
    ): CustomVlmValidationError? =
        when {
            displayName.trim().isEmpty() -> CustomVlmValidationError.DISPLAY_NAME_REQUIRED
            !hasModelFile -> CustomVlmValidationError.MODEL_FILE_REQUIRED
            !hasMmprojFile -> CustomVlmValidationError.MMPROJ_FILE_REQUIRED
            parseMaxImageDimension(maxImageDimensionInput) == null -> CustomVlmValidationError.MAX_IMAGE_DIMENSION_INVALID
            else -> null
        }

    fun generateCustomId(
        displayName: String,
        existingIds: Set<String> = emptySet(),
    ): String {
        val slug =
            displayName
                .trim()
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(32)
                .ifEmpty { "model" }
        val suffix = UUID.randomUUID().toString().substring(0, 8)
        var candidate = "${CustomVlmModelRecord.CUSTOM_ID_PREFIX}$slug-$suffix"
        while (candidate in existingIds) {
            candidate = "${CustomVlmModelRecord.CUSTOM_ID_PREFIX}$slug-${UUID.randomUUID().toString().substring(0, 8)}"
        }
        return candidate
    }

    fun deriveFileNameFromUrl(
        url: String,
        fallback: String,
    ): String {
        val rawSegment =
            try {
                URI(url.trim())
                    .path
                    ?.substringAfterLast('/')
                    ?.trim()
                    .orEmpty()
            } catch (_: Exception) {
                ""
            }
        return sanitizeGgufFileName(rawSegment, fallback)
    }

    fun sanitizeGgufFileName(
        rawName: String?,
        fallback: String,
    ): String {
        val cleaned =
            rawName
                ?.trim()
                ?.substringAfterLast('/')
                ?.substringAfterLast('\\')
                ?.replace(unsafeFileNameChars, "_")
                ?.trim('.')
                .orEmpty()
        val base = cleaned.ifEmpty { fallback }
        return if (base.endsWith(".gguf", ignoreCase = true)) {
            base
        } else {
            "$base.gguf"
        }
    }

    fun ensureDistinctArtifactNames(
        modelFileName: String,
        mmprojFileName: String,
    ): Pair<String, String> {
        val safeModel = sanitizeGgufFileName(modelFileName, "model.gguf")
        val safeMmproj = sanitizeGgufFileName(mmprojFileName, "mmproj.gguf")
        return if (safeModel.equals(safeMmproj, ignoreCase = true)) {
            safeModel to "mmproj-$safeMmproj"
        } else {
            safeModel to safeMmproj
        }
    }

    fun suggestDisplayNameFromFileName(fileName: String?): String =
        fileName
            ?.trim()
            ?.substringAfterLast('/')
            ?.removeSuffix(".gguf")
            ?.removeSuffix(".GGUF")
            ?.trim()
            .orEmpty()

    fun encodeRecords(records: List<CustomVlmModelRecord>): String = gson.toJson(records)

    fun decodeRecords(json: String?): List<CustomVlmModelRecord> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val parsed: List<CustomVlmModelRecord>? = gson.fromJson(json, recordListType)
            parsed
                .orEmpty()
                .filter { record ->
                    record.id.isNotBlank() &&
                        record.displayName.isNotBlank() &&
                        record.modelFileName.isNotBlank() &&
                        record.mmprojFileName.isNotBlank()
                }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
