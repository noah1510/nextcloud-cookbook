package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model

import kotlin.math.roundToInt

/**
 * Normalized crop rectangle with coordinates in [0f, 1f] relative to the rotated image dimensions.
 */
data class CropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    fun normalized(minSpan: Float = MIN_SPAN): CropRect {
        val clampedLeft = left.coerceIn(0f, 1f - minSpan)
        val clampedTop = top.coerceIn(0f, 1f - minSpan)
        val clampedRight = right.coerceIn(clampedLeft + minSpan, 1f)
        val clampedBottom = bottom.coerceIn(clampedTop + minSpan, 1f)
        return CropRect(
            left = clampedLeft,
            top = clampedTop,
            right = clampedRight,
            bottom = clampedBottom,
        )
    }

    fun isFullImage(epsilon: Float = 0.005f): Boolean =
        left <= epsilon &&
            top <= epsilon &&
            right >= 1f - epsilon &&
            bottom >= 1f - epsilon

    fun toPixelBounds(
        imageWidth: Int,
        imageHeight: Int,
    ): PixelCropBounds {
        require(imageWidth > 0 && imageHeight > 0) { "Image dimensions must be positive." }
        val safe = normalized()
        val x = (safe.left * imageWidth).roundToInt().coerceIn(0, imageWidth - 1)
        val y = (safe.top * imageHeight).roundToInt().coerceIn(0, imageHeight - 1)
        val maxRight = (safe.right * imageWidth).roundToInt().coerceIn(x + 1, imageWidth)
        val maxBottom = (safe.bottom * imageHeight).roundToInt().coerceIn(y + 1, imageHeight)
        return PixelCropBounds(
            x = x,
            y = y,
            width = maxRight - x,
            height = maxBottom - y,
        )
    }

    companion object {
        const val MIN_SPAN = 0.1f
        val FULL = CropRect(0f, 0f, 1f, 1f)
    }
}

data class PixelCropBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)
