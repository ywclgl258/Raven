package com.raven.app.feature.reader

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.media.reader.SourceCropBounds
import com.raven.app.core.media.reader.toSourceBounds

@Composable
internal fun rememberPageSourceBounds(
    loadedPage: LoadedReaderPage?,
    autoTrim: NormalizedCropRect,
    isRtl: Boolean,
    widePageHalf: WidePageHalf,
): SourceCropBounds? {
    val isWideSplit = widePageHalf != WidePageHalf.FULL &&
        loadedPage != null &&
        loadedPage.pixelWidth > loadedPage.pixelHeight * WIDE_PAGE_ASPECT_RATIO
    val source = remember(loadedPage, autoTrim, isWideSplit, isRtl, widePageHalf) {
        loadedPage?.let { loaded ->
            val bounds = autoTrim.toSourceBounds(loaded.pixelWidth, loaded.pixelHeight)
            if (!isWideSplit) {
                bounds
            } else {
                val halfWidth = (loaded.pixelWidth / 2).coerceAtLeast(1)
                val isFirstHalf = widePageHalf == WidePageHalf.FIRST_HALF
                val rightHalf = (isRtl && isFirstHalf) || (!isRtl && !isFirstHalf)
                if (rightHalf) {
                    val startX = loaded.pixelWidth - halfWidth
                    val trimmedStart = maxOf(bounds.offsetX, startX)
                    val trimmedEnd = minOf(bounds.offsetX + bounds.width, loaded.pixelWidth)
                    val trimmedWidth = trimmedEnd - trimmedStart
                    if (trimmedWidth > 0) {
                        bounds.copy(offsetX = trimmedStart, width = trimmedWidth)
                    } else {
                        bounds.copy(offsetX = startX, width = halfWidth)
                    }
                } else {
                    val trimmedStart = bounds.offsetX
                    val trimmedEnd = minOf(bounds.offsetX + bounds.width, halfWidth)
                    val trimmedWidth = trimmedEnd - trimmedStart
                    if (trimmedWidth > 0) {
                        bounds.copy(offsetX = trimmedStart, width = trimmedWidth)
                    } else {
                        bounds.copy(offsetX = 0, width = halfWidth)
                    }
                }
            }
        }
    }
    return source
}
