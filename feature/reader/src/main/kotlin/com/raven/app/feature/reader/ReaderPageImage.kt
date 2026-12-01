package com.raven.app.feature.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.media.reader.SourceCropBounds
import com.raven.app.core.model.ReaderFit
import kotlin.math.roundToInt

@Composable
internal fun ReaderPageImage(
    pageNumber: Int,
    loadedPage: LoadedReaderPage?,
    errorMessage: String?,
    fit: ReaderFit,
    cropPercent: Int,
    colorFilter: ColorFilter?,
    onRetry: () -> Unit,
    transform: ReaderZoomState,
    source: SourceCropBounds?,
) {
    when {
        loadedPage?.bitmap != null && source != null -> {
            val bitmap = loadedPage.bitmap
            val image = remember(bitmap) { bitmap.asImageBitmap() }
            val cropFactor = 1f + ReaderGeometry.clampCropPercent(cropPercent) / 100f
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "第 $pageNumber 页" }
                    .graphicsLayer {
                        val totalScale = transform.zoom * cropFactor
                        scaleX = totalScale
                        scaleY = totalScale
                        translationX = transform.pan.x
                        translationY = transform.pan.y
                    },
            ) {
                val fitScale = ReaderGeometry.baseFitScale(
                    bitmapWidth = source.width,
                    bitmapHeight = source.height,
                    containerWidth = size.width.roundToInt(),
                    containerHeight = size.height.roundToInt(),
                    fit = fit,
                )
                if (fitScale > 0f) {
                    val width = (source.width * fitScale).roundToInt().coerceAtLeast(1)
                    val height = (source.height * fitScale).roundToInt().coerceAtLeast(1)
                    drawImage(
                        image = image,
                        srcOffset = IntOffset(source.offsetX, source.offsetY),
                        srcSize = IntSize(source.width, source.height),
                        dstOffset = IntOffset(
                            ((size.width - width) / 2).roundToInt(),
                            ((size.height - height) / 2).roundToInt(),
                        ),
                        dstSize = IntSize(width, height),
                        colorFilter = colorFilter,
                    )
                }
            }
        }
        errorMessage != null -> {
            ReaderPageErrorCard(
                pageNumber = pageNumber,
                message = errorMessage,
                onRetry = onRetry,
            )
        }
        else -> {
            ReaderPageLoadingIndicator(pageNumber = pageNumber)
        }
    }
}
