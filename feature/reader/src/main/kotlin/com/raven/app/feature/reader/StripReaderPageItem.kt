package com.raven.app.feature.reader

import android.annotation.SuppressLint

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.media.reader.toSourceBounds

/**
 * Vertical continuous strip page item preserving per-page aspect ratios from [ReaderViewModel]
 * so scrolling across already-measured pages never causes placeholder height jumping, with inline
 * per-page retry button on decode/network error.
 */
@SuppressLint("ModifierParameter") // Secondary slot for the loading/error overlay; root already uses modifier.
@Composable
internal fun StripReaderPageItem(
    pageNumber: Int,
    loadedPage: LoadedReaderPage?,
    errorMessage: String?,
    preservedAspectRatio: Float?,
    cropPercent: Int,
    colorFilter: ColorFilter?,
    autoTrim: NormalizedCropRect,
    onRetry: () -> Unit,
    statusModifier: Modifier,
    modifier: Modifier = Modifier,
    canvasBackground: Color = LocalRavenColors.current.canvas,
) {
    val fullRatio = loadedPage?.aspectRatio ?: preservedAspectRatio
    val resolvedRatio = RavenFormatters.clampAspectRatio(
        aspectRatio = fullRatio?.let { it * autoTrim.contentWidthFraction / autoTrim.contentHeightFraction },
        defaultRatio = DEFAULT_PAGE_ASPECT_RATIO,
        minRatio = STRIP_MIN_ASPECT_RATIO,
        maxRatio = STRIP_MAX_ASPECT_RATIO,
    )
    val cropFactor = 1f + ReaderGeometry.clampCropPercent(cropPercent) / 100f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(resolvedRatio)
            .background(canvasBackground)
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        if (loadedPage?.bitmap != null) {
            val source = remember(loadedPage, autoTrim) {
                autoTrim.toSourceBounds(loadedPage.pixelWidth, loadedPage.pixelHeight)
            }
            ReaderPageImage(
                page = loadedPage,
                pageNumber = pageNumber,
                source = source,
                contentScale = ContentScale.FillWidth,
                colorFilter = colorFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = cropFactor
                        scaleY = cropFactor
                    },
            )
        } else Box(statusModifier) {
            if (errorMessage != null) {
                ReaderPageErrorCard(
                    pageNumber = pageNumber,
                    message = errorMessage,
                    onRetry = onRetry,
                )
            } else {
                ReaderPageLoadingIndicator(pageNumber = pageNumber)
            }
        }
    }
}
