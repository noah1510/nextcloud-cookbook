package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedVlmImage(
    val width: Int,
    val height: Int,
    val rgbBytes: ByteArray,
)

/**
 * Decodes, EXIF-orients, optionally rotates/crops, downscales, and packs an image into raw RGB24
 * bytes suitable for llama.cpp's `mtmd_bitmap_init(nx, ny, rgb)`.
 */
@Singleton
class VlmImagePreprocessor
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        suspend fun prepareImage(
            uri: Uri,
            cropRect: CropRect,
            userRotationDegrees: Int,
            maxDimension: Int,
        ): PreparedVlmImage =
            withContext(Dispatchers.IO) {
                val orientedBitmap =
                    loadOrientedBitmap(
                        uri = uri,
                        maxDecodeDimension = max(maxDimension * 2, DEFAULT_MAX_DECODE_DIMENSION),
                        extraRotationDegrees = userRotationDegrees,
                    ) ?: throw IOException("Failed to decode image from URI: $uri")

                var croppedBitmap: Bitmap? = null
                var resizedBitmap: Bitmap? = null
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

                    val finalBitmap =
                        scaleToMaxDimension(cropSource, maxDimension).also {
                            if (it !== cropSource) {
                                resizedBitmap = it
                            }
                        }

                    PreparedVlmImage(
                        width = finalBitmap.width,
                        height = finalBitmap.height,
                        rgbBytes = extractRgb24Bytes(finalBitmap),
                    )
                } finally {
                    if (resizedBitmap != null && resizedBitmap !== croppedBitmap && resizedBitmap !== orientedBitmap) {
                        resizedBitmap?.recycle()
                    }
                    if (croppedBitmap != null && croppedBitmap !== orientedBitmap) {
                        croppedBitmap?.recycle()
                    }
                    orientedBitmap.recycle()
                }
            }

        suspend fun loadPreviewBitmap(
            uri: Uri,
            userRotationDegrees: Int,
            maxDimension: Int = PREVIEW_MAX_DIMENSION,
        ): Bitmap? =
            withContext(Dispatchers.IO) {
                loadOrientedBitmap(
                    uri = uri,
                    maxDecodeDimension = maxDimension,
                    extraRotationDegrees = userRotationDegrees,
                )
            }

        private fun loadOrientedBitmap(
            uri: Uri,
            maxDecodeDimension: Int,
            extraRotationDegrees: Int,
        ): Bitmap? {
            val bounds =
                BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return null

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val exifRotation = readExifRotationDegrees(uri)
            val decodeOptions =
                BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDecodeDimension)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }

            val decoded =
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOptions)
                } ?: return null

            val totalRotation = ((exifRotation + extraRotationDegrees) % 360 + 360) % 360
            if (totalRotation == 0) {
                return decoded
            }

            val matrix = Matrix().apply { postRotate(totalRotation.toFloat()) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated !== decoded) {
                decoded.recycle()
            }
            return rotated
        }

        private fun readExifRotationDegrees(uri: Uri): Int =
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270
                        else -> 0
                    }
                } ?: 0
            }.getOrDefault(0)

        companion object {
            private const val DEFAULT_MAX_DECODE_DIMENSION = 2048
            private const val PREVIEW_MAX_DIMENSION = 1400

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
