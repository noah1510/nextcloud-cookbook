package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedVlmImage(
    val width: Int,
    val height: Int,
    val rgbBytes: ByteArray,
)

data class PreparedRemoteVlmImage(
    val width: Int,
    val height: Int,
    val jpegBytes: ByteArray,
)

/**
 * Persists picked/captured images to app-private cache, decodes via platform ImageDecoder
 * (API 28+, supporting JPEG/PNG/WebP/HEIF/HEIC/AVIF/UltraHDR and EXIF orientation) with
 * BitmapFactory fallback, applies optional rotation/crop/resize, and packs RGB24 bytes for
 * llama.cpp's `mtmd_bitmap_init(nx, ny, rgb)`.
 */
@Singleton
class VlmImagePreprocessor
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val scanCacheDir: File
            get() = File(context.cacheDir, SCAN_CACHE_DIR_NAME).apply { mkdirs() }

        /**
         * Copies a picked or captured image into a seekable app-private cache file so subsequent
         * preview, rotation, crop, and inference passes never lose temporary Photo Picker URI
         * permissions or fail on non-reopenable content streams.
         */
        suspend fun persistImageToCache(sourceUri: Uri): Uri =
            withContext(Dispatchers.IO) {
                if (sourceUri.scheme == "file") {
                    val existing = sourceUri.path?.let(::File)
                    if (existing != null && existing.isFile && existing.length() > 0L) {
                        return@withContext sourceUri
                    }
                }

                pruneOldScanCacheFiles()
                val targetFile = File(scanCacheDir, "scan-${UUID.randomUUID()}.img")

                val input =
                    openUriInputStream(sourceUri)
                        ?: throw IOException("Could not open image stream for URI ($sourceUri).")

                var bytesCopied = 0L
                input.use { stream ->
                    FileOutputStream(targetFile).use { out ->
                        bytesCopied = stream.copyTo(out, bufferSize = COPY_BUFFER_SIZE)
                    }
                }

                if (bytesCopied <= 0L || !targetFile.isFile || targetFile.length() <= 0L) {
                    targetFile.delete()
                    throw IOException("Selected image file was empty ($sourceUri).")
                }

                Timber.d("Persisted scan image ($bytesCopied bytes) to ${targetFile.absolutePath}")
                Uri.fromFile(targetFile)
            }

        suspend fun prepareImage(
            uri: Uri,
            cropRect: CropRect,
            userRotationDegrees: Int,
            maxDimension: Int,
        ): PreparedVlmImage =
            withContext(Dispatchers.IO) {
                val orientedBitmap =
                    loadOrientedBitmapOrThrow(
                        uri = uri,
                        maxDecodeDimension = max(maxDimension * 2, DEFAULT_MAX_DECODE_DIMENSION),
                        extraRotationDegrees = userRotationDegrees,
                    )

                var croppedBitmap: Bitmap? = null
                var resizedBitmap: Bitmap? = null
                var argbBitmap: Bitmap? = null
                try {
                    val cropSource =
                        if (cropRect.isFullImage()) {
                            orientedBitmap
                        } else {
                            val bounds = cropRect.toPixelBounds(orientedBitmap.width, orientedBitmap.height)
                            Bitmap
                                .createBitmap(
                                    orientedBitmap,
                                    bounds.x,
                                    bounds.y,
                                    bounds.width,
                                    bounds.height,
                                ).also { croppedBitmap = it }
                        }

                    val scaledBitmap =
                        scaleToMaxDimension(cropSource, maxDimension).also {
                            if (it !== cropSource) {
                                resizedBitmap = it
                            }
                        }

                    val finalBitmap =
                        ensureArgb8888(scaledBitmap).also {
                            if (it !== scaledBitmap) {
                                argbBitmap = it
                            }
                        }

                    PreparedVlmImage(
                        width = finalBitmap.width,
                        height = finalBitmap.height,
                        rgbBytes = extractRgb24Bytes(finalBitmap),
                    )
                } finally {
                    if (argbBitmap != null &&
                        argbBitmap !== resizedBitmap &&
                        argbBitmap !== croppedBitmap &&
                        argbBitmap !== orientedBitmap
                    ) {
                        argbBitmap?.recycle()
                    }
                    if (resizedBitmap != null && resizedBitmap !== croppedBitmap && resizedBitmap !== orientedBitmap) {
                        resizedBitmap?.recycle()
                    }
                    if (croppedBitmap != null && croppedBitmap !== orientedBitmap) {
                        croppedBitmap?.recycle()
                    }
                    orientedBitmap.recycle()
                }
            }

        suspend fun prepareImageForUpload(
            uri: Uri,
            cropRect: CropRect,
            userRotationDegrees: Int,
            maxDimension: Int = DEFAULT_REMOTE_MAX_DIMENSION,
            jpegQuality: Int = DEFAULT_REMOTE_JPEG_QUALITY,
        ): PreparedRemoteVlmImage =
            withContext(Dispatchers.IO) {
                val orientedBitmap =
                    loadOrientedBitmapOrThrow(
                        uri = uri,
                        maxDecodeDimension = max(maxDimension * 2, DEFAULT_MAX_DECODE_DIMENSION),
                        extraRotationDegrees = userRotationDegrees,
                    )

                var croppedBitmap: Bitmap? = null
                var resizedBitmap: Bitmap? = null
                var argbBitmap: Bitmap? = null
                try {
                    val cropSource =
                        if (cropRect.isFullImage()) {
                            orientedBitmap
                        } else {
                            val bounds = cropRect.toPixelBounds(orientedBitmap.width, orientedBitmap.height)
                            Bitmap
                                .createBitmap(
                                    orientedBitmap,
                                    bounds.x,
                                    bounds.y,
                                    bounds.width,
                                    bounds.height,
                                ).also { croppedBitmap = it }
                        }

                    val scaledBitmap =
                        scaleToMaxDimension(cropSource, maxDimension).also {
                            if (it !== cropSource) {
                                resizedBitmap = it
                            }
                        }

                    val finalBitmap =
                        ensureArgb8888(scaledBitmap).also {
                            if (it !== scaledBitmap) {
                                argbBitmap = it
                            }
                        }

                    val output = ByteArrayOutputStream()
                    if (!finalBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, output)) {
                        throw IOException("Failed to encode recipe photo as JPEG.")
                    }

                    PreparedRemoteVlmImage(
                        width = finalBitmap.width,
                        height = finalBitmap.height,
                        jpegBytes = output.toByteArray(),
                    )
                } finally {
                    if (argbBitmap != null &&
                        argbBitmap !== resizedBitmap &&
                        argbBitmap !== croppedBitmap &&
                        argbBitmap !== orientedBitmap
                    ) {
                        argbBitmap?.recycle()
                    }
                    if (resizedBitmap != null && resizedBitmap !== croppedBitmap && resizedBitmap !== orientedBitmap) {
                        resizedBitmap?.recycle()
                    }
                    if (croppedBitmap != null && croppedBitmap !== orientedBitmap) {
                        croppedBitmap?.recycle()
                    }
                    orientedBitmap.recycle()
                }
            }

        /**
         * Generates a small, clearly readable synthetic recipe card used by the local
         * configuration test/benchmark.
         */
        suspend fun createDiagnosticImageForLocal(maxDimension: Int = DIAGNOSTIC_IMAGE_DIMENSION): PreparedVlmImage =
            withContext(Dispatchers.IO) {
                val bitmap = createDiagnosticBitmap(maxDimension)
                try {
                    val argbBitmap = ensureArgb8888(bitmap)
                    PreparedVlmImage(
                        width = argbBitmap.width,
                        height = argbBitmap.height,
                        rgbBytes = extractRgb24Bytes(argbBitmap),
                    )
                } finally {
                    bitmap.recycle()
                }
            }

        /**
         * Generates a small, clearly readable synthetic recipe card encoded as JPEG for
         * the remote endpoint configuration test.
         */
        suspend fun createDiagnosticImageForUpload(
            maxDimension: Int = DIAGNOSTIC_IMAGE_DIMENSION,
            jpegQuality: Int = DEFAULT_REMOTE_JPEG_QUALITY,
        ): PreparedRemoteVlmImage =
            withContext(Dispatchers.IO) {
                val bitmap = createDiagnosticBitmap(maxDimension)
                try {
                    val argbBitmap = ensureArgb8888(bitmap)
                    val output = ByteArrayOutputStream()
                    if (!argbBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, output)) {
                        throw IOException("Failed to encode diagnostic recipe image as JPEG.")
                    }
                    PreparedRemoteVlmImage(
                        width = argbBitmap.width,
                        height = argbBitmap.height,
                        jpegBytes = output.toByteArray(),
                    )
                } finally {
                    bitmap.recycle()
                }
            }

        private fun createDiagnosticBitmap(size: Int): Bitmap {
            val dimension = size.coerceIn(256, 1024)
            val bitmap = Bitmap.createBitmap(dimension, dimension, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(250, 248, 240))
            val titlePaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = dimension * 0.065f
                    typeface = Typeface.DEFAULT_BOLD
                }
            val bodyPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(30, 30, 30)
                    textSize = dimension * 0.048f
                }
            val lines =
                listOf(
                    "Test Recipe" to true,
                    "Servings: 2" to false,
                    "Ingredients:" to true,
                    "2 eggs" to false,
                    "1 cup flour" to false,
                    "Instructions:" to true,
                    "1. Mix eggs and flour." to false,
                    "2. Cook for 5 minutes." to false,
                )
            var y = dimension * 0.13f
            val lineHeight = dimension * 0.1f
            for ((text, bold) in lines) {
                canvas.drawText(text, dimension * 0.08f, y, if (bold) titlePaint else bodyPaint)
                y += lineHeight
            }
            return bitmap
        }

        suspend fun loadPreviewBitmap(
            uri: Uri,
            userRotationDegrees: Int,
            maxDimension: Int = PREVIEW_MAX_DIMENSION,
        ): Bitmap =
            withContext(Dispatchers.IO) {
                loadOrientedBitmapOrThrow(
                    uri = uri,
                    maxDecodeDimension = maxDimension,
                    extraRotationDegrees = userRotationDegrees,
                )
            }

        private fun loadOrientedBitmapOrThrow(
            uri: Uri,
            maxDecodeDimension: Int,
            extraRotationDegrees: Int,
        ): Bitmap {
            var imageDecoderFailure: Throwable? = null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    val decoded = decodeWithImageDecoder(uri, maxDecodeDimension)
                    return applyExtraRotation(ensureArgb8888(decoded), extraRotationDegrees)
                } catch (e: Throwable) {
                    imageDecoderFailure = e
                    Timber.w(e, "ImageDecoder failed for $uri, falling back to BitmapFactory")
                }
            }

            return try {
                val decoded = decodeWithBitmapFactory(uri, maxDecodeDimension, extraRotationDegrees)
                ensureArgb8888(decoded)
            } catch (fallbackError: Throwable) {
                val details =
                    buildString {
                        append("Failed to decode image (scheme=${uri.scheme}). ")
                        if (imageDecoderFailure != null) {
                            append("ImageDecoder: ${imageDecoderFailure.javaClass.simpleName}: ${imageDecoderFailure.message}. ")
                        }
                        append("BitmapFactory: ${fallbackError.javaClass.simpleName}: ${fallbackError.message}")
                    }
                throw IOException(details, fallbackError)
            }
        }

        @RequiresApi(Build.VERSION_CODES.P)
        private fun decodeWithImageDecoder(
            uri: Uri,
            maxDecodeDimension: Int,
        ): Bitmap {
            val source =
                if (uri.scheme == "file" && !uri.path.isNullOrEmpty()) {
                    ImageDecoder.createSource(File(requireNotNull(uri.path)))
                } else {
                    ImageDecoder.createSource(context.contentResolver, uri)
                }

            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val srcWidth = info.size.width
                val srcHeight = info.size.height
                val largest = max(srcWidth, srcHeight)
                if (largest > maxDecodeDimension && maxDecodeDimension > 0) {
                    val scale = maxDecodeDimension.toFloat() / largest.toFloat()
                    val targetWidth = (srcWidth * scale).roundToInt().coerceAtLeast(1)
                    val targetHeight = (srcHeight * scale).roundToInt().coerceAtLeast(1)
                    decoder.setTargetSize(targetWidth, targetHeight)
                }
            }
        }

        private fun decodeWithBitmapFactory(
            uri: Uri,
            maxDecodeDimension: Int,
            extraRotationDegrees: Int,
        ): Bitmap {
            val localFile = uri.takeIf { it.scheme == "file" }?.path?.let(::File)

            val bounds =
                BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
            if (localFile != null) {
                BitmapFactory.decodeFile(localFile.absolutePath, bounds)
            } else {
                openUriInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                } ?: throw IOException("Unable to open input stream for bounds decoding.")
            }

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw IOException("Unsupported or unreadable image format (bounds=${bounds.outWidth}x${bounds.outHeight}).")
            }

            val exifRotation = readExifRotationDegrees(uri, localFile)
            val decodeOptions =
                BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDecodeDimension)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }

            val decoded =
                if (localFile != null) {
                    BitmapFactory.decodeFile(localFile.absolutePath, decodeOptions)
                } else {
                    openUriInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, decodeOptions)
                    }
                } ?: throw IOException("BitmapFactory returned null for $uri.")

            val totalRotation = ((exifRotation + extraRotationDegrees) % 360 + 360) % 360
            return applyExtraRotation(decoded, totalRotation)
        }

        private fun applyExtraRotation(
            bitmap: Bitmap,
            rotationDegrees: Int,
        ): Bitmap {
            val normalized = ((rotationDegrees % 360) + 360) % 360
            if (normalized == 0) return bitmap
            val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) {
                bitmap.recycle()
            }
            return rotated
        }

        private fun ensureArgb8888(bitmap: Bitmap): Bitmap {
            if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
            val converted = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return bitmap
            if (converted !== bitmap) {
                bitmap.recycle()
            }
            return converted
        }

        private fun openUriInputStream(uri: Uri): InputStream? {
            if (uri.scheme == "file" && !uri.path.isNullOrEmpty()) {
                return File(requireNotNull(uri.path)).inputStream()
            }
            val direct = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            if (direct != null) return direct
            return runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.let { pfd ->
                    ParcelFileDescriptor.AutoCloseInputStream(pfd)
                }
            }.getOrNull()
        }

        private fun readExifRotationDegrees(
            uri: Uri,
            localFile: File?,
        ): Int =
            runCatching {
                val exif =
                    if (localFile != null) {
                        ExifInterface(localFile.absolutePath)
                    } else {
                        openUriInputStream(uri)?.use { stream -> ExifInterface(stream) }
                    }
                when (exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }.getOrDefault(0)

        private fun pruneOldScanCacheFiles() {
            runCatching {
                val files = scanCacheDir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
                files.drop(MAX_CACHED_SCAN_FILES).forEach { it.delete() }
            }
        }

        companion object {
            private const val SCAN_CACHE_DIR_NAME = "recipe_scans"
            private const val MAX_CACHED_SCAN_FILES = 5
            private const val COPY_BUFFER_SIZE = 32 * 1024
            private const val DEFAULT_MAX_DECODE_DIMENSION = 2048
            private const val PREVIEW_MAX_DIMENSION = 1400
            internal const val DEFAULT_REMOTE_MAX_DIMENSION = 1536
            internal const val DEFAULT_REMOTE_JPEG_QUALITY = 85
            internal const val DIAGNOSTIC_IMAGE_DIMENSION = 512

            internal fun calculateInSampleSize(
                width: Int,
                height: Int,
                targetMaxDimension: Int,
            ): Int {
                var sampleSize = 1
                val largestSide = max(width, height)
                while (largestSide / (sampleSize * 2) >= targetMaxDimension) {
                    sampleSize *= 2
                }
                return sampleSize
            }

            internal fun scaleToMaxDimension(
                bitmap: Bitmap,
                maxDimension: Int,
            ): Bitmap {
                val largestSide = max(bitmap.width, bitmap.height)
                if (largestSide <= maxDimension) return bitmap

                val scale = maxDimension.toFloat() / largestSide.toFloat()
                val targetWidth = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
                val targetHeight = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
                return Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
            }

            internal fun extractRgb24Bytes(bitmap: Bitmap): ByteArray {
                val width = bitmap.width
                val height = bitmap.height
                val pixels = IntArray(width * height)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

                val rgb = ByteArray(width * height * 3)
                var outIndex = 0
                for (pixel in pixels) {
                    rgb[outIndex++] = ((pixel shr 16) and 0xFF).toByte()
                    rgb[outIndex++] = ((pixel shr 8) and 0xFF).toByte()
                    rgb[outIndex++] = (pixel and 0xFF).toByte()
                }
                return rgb
            }
        }
    }
