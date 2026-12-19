package de.lukasneugebauer.nextcloudcookbook.recipescan.presentation.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.CropRect
import kotlin.math.hypot

private enum class CropDragTarget {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    MOVE,
}

/**
 * Lightweight, 100% Compose crop overlay allowing the user to frame a recipe page before
 * sending the image to the local Vision-Language Model.
 */
@Composable
fun RecipeCropOverlay(
    bitmap: Bitmap,
    cropRect: CropRect,
    onCropRectChange: (CropRect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val aspectRatio = (bitmap.width.toFloat() / bitmap.height.toFloat()).coerceIn(0.35f, 3.0f)
    val latestCrop by rememberUpdatedState(cropRect)
    val latestOnChange by rememberUpdatedState(onCropRectChange)
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var activeTarget by remember { mutableStateOf<CropDragTarget?>(null) }

    val frameColor = MaterialTheme.colorScheme.primary

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .heightIn(max = 420.dp)
                    .aspectRatio(aspectRatio, matchHeightConstraintsFirst = aspectRatio < 1f)
                    .background(Color.Black)
                    .onSizeChanged { canvasSize = it },
        ) {
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )

            Canvas(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    val width = canvasSize.width.toFloat()
                                    val height = canvasSize.height.toFloat()
                                    if (width <= 0f || height <= 0f) return@detectDragGestures

                                    val rect = latestCrop
                                    val leftPx = rect.left * width
                                    val topPx = rect.top * height
                                    val rightPx = rect.right * width
                                    val bottomPx = rect.bottom * height
                                    val handleRadiusPx = 36.dp.toPx()

                                    val corners =
                                        listOf(
                                            CropDragTarget.TOP_LEFT to Offset(leftPx, topPx),
                                            CropDragTarget.TOP_RIGHT to Offset(rightPx, topPx),
                                            CropDragTarget.BOTTOM_LEFT to Offset(leftPx, bottomPx),
                                            CropDragTarget.BOTTOM_RIGHT to Offset(rightPx, bottomPx),
                                        )
                                    val nearestCorner =
                                        corners
                                            .minByOrNull { (_, point) ->
                                                hypot(startOffset.x - point.x, startOffset.y - point.y)
                                            }?.takeIf { (_, point) ->
                                                hypot(startOffset.x - point.x, startOffset.y - point.y) <= handleRadiusPx
                                            }?.first

                                    activeTarget =
                                        nearestCorner
                                            ?: if (
                                                startOffset.x in leftPx..rightPx &&
                                                startOffset.y in topPx..bottomPx
                                            ) {
                                                CropDragTarget.MOVE
                                            } else {
                                                null
                                            }
                                },
                                onDragEnd = { activeTarget = null },
                                onDragCancel = { activeTarget = null },
                                onDrag = { change, dragAmount ->
                                    val target = activeTarget ?: return@detectDragGestures
                                    val width = canvasSize.width.toFloat()
                                    val height = canvasSize.height.toFloat()
                                    if (width <= 0f || height <= 0f) return@detectDragGestures

                                    change.consume()
                                    val dx = dragAmount.x / width
                                    val dy = dragAmount.y / height
                                    val rect = latestCrop
                                    val minSpan = CropRect.MIN_SPAN

                                    val updated =
                                        when (target) {
                                            CropDragTarget.TOP_LEFT ->
                                                rect.copy(
                                                    left = (rect.left + dx).coerceIn(0f, rect.right - minSpan),
                                                    top = (rect.top + dy).coerceIn(0f, rect.bottom - minSpan),
                                                )

                                            CropDragTarget.TOP_RIGHT ->
                                                rect.copy(
                                                    right = (rect.right + dx).coerceIn(rect.left + minSpan, 1f),
                                                    top = (rect.top + dy).coerceIn(0f, rect.bottom - minSpan),
                                                )

                                            CropDragTarget.BOTTOM_LEFT ->
                                                rect.copy(
                                                    left = (rect.left + dx).coerceIn(0f, rect.right - minSpan),
                                                    bottom = (rect.bottom + dy).coerceIn(rect.top + minSpan, 1f),
                                                )

                                            CropDragTarget.BOTTOM_RIGHT ->
                                                rect.copy(
                                                    right = (rect.right + dx).coerceIn(rect.left + minSpan, 1f),
                                                    bottom = (rect.bottom + dy).coerceIn(rect.top + minSpan, 1f),
                                                )

                                            CropDragTarget.MOVE -> {
                                                val spanX = rect.right - rect.left
                                                val spanY = rect.bottom - rect.top
                                                val newLeft = (rect.left + dx).coerceIn(0f, 1f - spanX)
                                                val newTop = (rect.top + dy).coerceIn(0f, 1f - spanY)
                                                CropRect(
                                                    left = newLeft,
                                                    top = newTop,
                                                    right = newLeft + spanX,
                                                    bottom = newTop + spanY,
                                                )
                                            }
                                        }

                                    latestOnChange(updated.normalized())
                                },
                            )
                        },
            ) {
                val leftPx = cropRect.left * size.width
                val topPx = cropRect.top * size.height
                val rightPx = cropRect.right * size.width
                val bottomPx = cropRect.bottom * size.height
                val cropWidth = rightPx - leftPx
                val cropHeight = bottomPx - topPx
                val scrim = Color.Black.copy(alpha = 0.55f)

                // Dimmed outside regions
                drawRect(color = scrim, topLeft = Offset.Zero, size = Size(size.width, topPx))
                drawRect(
                    color = scrim,
                    topLeft = Offset(0f, bottomPx),
                    size = Size(size.width, (size.height - bottomPx).coerceAtLeast(0f)),
                )
                drawRect(
                    color = scrim,
                    topLeft = Offset(0f, topPx),
                    size = Size(leftPx, cropHeight),
                )
                drawRect(
                    color = scrim,
                    topLeft = Offset(rightPx, topPx),
                    size = Size((size.width - rightPx).coerceAtLeast(0f), cropHeight),
                )

                // Rule-of-thirds guide lines
                val guideColor = Color.White.copy(alpha = 0.35f)
                val guideStroke = 1.dp.toPx()
                for (i in 1..2) {
                    val x = leftPx + cropWidth * (i / 3f)
                    val y = topPx + cropHeight * (i / 3f)
                    drawLine(guideColor, Offset(x, topPx), Offset(x, bottomPx), strokeWidth = guideStroke)
                    drawLine(guideColor, Offset(leftPx, y), Offset(rightPx, y), strokeWidth = guideStroke)
                }

                // Outer border
                drawRect(
                    color = Color.White,
                    topLeft = Offset(leftPx, topPx),
                    size = Size(cropWidth, cropHeight),
                    style = Stroke(width = 2.dp.toPx()),
                )

                // Corner handles
                val handleRadius = 10.dp.toPx()
                val corners =
                    listOf(
                        Offset(leftPx, topPx),
                        Offset(rightPx, topPx),
                        Offset(leftPx, bottomPx),
                        Offset(rightPx, bottomPx),
                    )
                corners.forEach { corner ->
                    drawCircle(color = frameColor, radius = handleRadius, center = corner)
                    drawCircle(color = Color.White, radius = handleRadius * 0.55f, center = corner)
                }
            }
        }
    }
}
