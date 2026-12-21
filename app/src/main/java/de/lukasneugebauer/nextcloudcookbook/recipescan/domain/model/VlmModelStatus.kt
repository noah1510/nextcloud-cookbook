package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

sealed interface VlmModelDownloadState {
    data object NotInstalled : VlmModelDownloadState

    data class Downloading(
        val modelId: String,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val currentFileName: String,
        val currentFileIndex: Int,
        val totalFiles: Int,
    ) : VlmModelDownloadState {
        val progress: Float
            get() =
                if (totalBytes > 0L) {
                    (bytesDownloaded.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                } else {
                    0f
                }

        val isIndeterminate: Boolean
            get() = totalBytes <= 0L
    }

    data class Importing(
        val modelId: String,
        val bytesCopied: Long,
        val totalBytes: Long,
        val currentFileName: String,
        val currentFileIndex: Int,
        val totalFiles: Int,
    ) : VlmModelDownloadState {
        val progress: Float
            get() =
                if (totalBytes > 0L) {
                    (bytesCopied.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                } else {
                    0f
                }

        val isIndeterminate: Boolean
            get() = totalBytes <= 0L
    }

    data class Verifying(
        val modelId: String,
        val currentFileName: String,
    ) : VlmModelDownloadState

    data class Installed(
        val modelId: String,
        val totalBytesOnDisk: Long,
    ) : VlmModelDownloadState

    data class Error(
        val modelId: String,
        val message: String,
    ) : VlmModelDownloadState
}

data class InstalledModelPaths(
    val modelSpec: VlmModelSpec,
    val modelPath: String,
    val mmprojPath: String,
)

data class DeviceCapabilityInfo(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val availableStorageBytes: Long,
    val supportedAbis: List<String>,
    val isArm64Supported: Boolean,
    val isNativeLibraryAvailable: Boolean,
) {
    val totalRamGb: Double
        get() = totalRamBytes.toDouble() / BYTES_PER_GIB

    val availableStorageGb: Double
        get() = availableStorageBytes.toDouble() / BYTES_PER_GIB

    fun hasRecommendedRamFor(spec: VlmModelSpec): Boolean = totalRamGb >= spec.recommendedMinRamGb - 0.5

    fun hasSufficientStorageFor(spec: VlmModelSpec): Boolean =
        if (spec.totalSizeBytes <= 0L) {
            availableStorageBytes >= STORAGE_SAFETY_MARGIN_BYTES
        } else {
            availableStorageBytes >= spec.totalSizeBytes + STORAGE_SAFETY_MARGIN_BYTES
        }

    companion object {
        private const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0
        private const val STORAGE_SAFETY_MARGIN_BYTES = 256L * 1024L * 1024L
    }
}
