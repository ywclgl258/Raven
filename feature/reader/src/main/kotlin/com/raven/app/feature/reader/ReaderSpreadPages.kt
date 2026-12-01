package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.media.reader.toSourceBounds

@Composable
internal fun ReaderSpreadPages(
    sheetPages: List<Int>,
    pagesMap: Map<Int, LoadedReaderPage>,
    errorsMap: Map<Int, String>,
    cropPercent: Int,
    colorFilter: ColorFilter?,
    autoTrimForPage: (Int) -> NormalizedCropRect,
    onRetryPage: (Int) -> Unit,
    bookPostureSplit: BookPostureSplit?,
    transform: ReaderZoomState,
) {
    val cropFactor = 1f + ReaderGeometry.clampCropPercent(cropPercent) / 100f
    val hingeSplit = bookPostureSplit?.takeIf { sheetPages.size == 2 }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val totalScale = transform.zoom * cropFactor
                scaleX = totalScale
                scaleY = totalScale
                translationX = transform.pan.x
                translationY = transform.pan.y
            },
        horizontalArrangement = if (hingeSplit != null) {
            Arrangement.Start
        } else {
            Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        sheetPages.forEachIndexed { slotIndex, pageNum ->
            if (hingeSplit != null && slotIndex == 1) {
                Spacer(modifier = Modifier.width(hingeSplit.hingeWidthDp))
            }
            val loaded = pagesMap[pageNum]
            val err = errorsMap[pageNum]
            val paneModifier = if (hingeSplit != null) {
                val paneWidth = if (slotIndex == 0) hingeSplit.leftPaneWidthDp else hingeSplit.rightPaneWidthDp
                Modifier.width(paneWidth).fillMaxHeight()
            } else {
                Modifier.weight(1f).fillMaxHeight()
            }
            Box(
                modifier = paneModifier,
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loaded?.bitmap != null -> {
                        val trim = autoTrimForPage(pageNum)
                        val source = remember(loaded, trim) {
                            trim.toSourceBounds(loaded.pixelWidth, loaded.pixelHeight)
                        }
                        ReaderPageImage(
                            page = loaded,
                            pageNumber = pageNum,
                            source = source,
                            contentScale = ContentScale.Fit,
                            colorFilter = colorFilter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    err != null -> {
                        ReaderPageErrorCard(
                            pageNumber = pageNum,
                            message = err,
                            onRetry = { onRetryPage(pageNum) },
                        )
                    }
                    else -> {
                        ReaderPageLoadingIndicator(pageNumber = pageNum)
                    }
                }
            }
        }
    }
}
