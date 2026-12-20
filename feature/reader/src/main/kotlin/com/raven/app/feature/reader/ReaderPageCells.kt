package com.raven.app.feature.reader

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RAVEN_SLOW_LOAD_MS
import com.raven.app.core.designsystem.component.RavenAnimatedLabel
import com.raven.app.core.designsystem.component.rememberRavenSkeletonVisible
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenStatePanel
import com.raven.app.core.designsystem.component.staggeredReveal
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.media.reader.SourceCropBounds

/** Shared page-cell building blocks for the paged, spread and continuous-strip viewports. */

@Composable
internal fun ReaderPageImage(
    page: LoadedReaderPage,
    pageNumber: Int,
    source: SourceCropBounds,
    contentScale: ContentScale,
    colorFilter: ColorFilter?,
    modifier: Modifier,
) {
    val bitmap = checkNotNull(page.bitmap)
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val painter = remember(image, source) {
        BitmapPainter(
            image = image,
            srcOffset = IntOffset(source.offsetX, source.offsetY),
            srcSize = IntSize(source.width, source.height),
        )
    }
    Image(
        painter = painter,
        contentDescription = "第 $pageNumber 页",
        modifier = modifier,
        contentScale = contentScale,
        colorFilter = colorFilter,
    )
}

@Composable
internal fun ReaderPageLoadingIndicator(pageNumber: Int) {
    val colors = LocalRavenColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(16.dp).testTag("reader_page_loading"),
    ) {
        RavenCircularProgress(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.5.dp,
            color = colors.crimson,
            trackColor = colors.surface3,
        )
        val slow = rememberRavenSkeletonVisible(RAVEN_SLOW_LOAD_MS)
        val label = stringResource(if (slow) R.string.reader_page_waiting else R.string.reader_page_loading, pageNumber)
        RavenAnimatedLabel(label, contentAlignment = Alignment.Center) {
            Text(it, style = RavenTabularTextStyle, color = colors.inkSecondary, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun ReaderPageErrorCard(
    pageNumber: Int,
    message: String,
    onRetry: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenStatePanel(
        modifier = Modifier.widthIn(max = 440.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        tag = "reader_page_error",
        panelModifier = Modifier.staggeredReveal(index = 0).ravenCardSurface(),
    ) { compact ->
        if (!compact) {
            Icon(
                imageVector = RavenIcons.Outlined.BrokenImage,
                contentDescription = null,
                tint = colors.error,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = "第 $pageNumber 页加载失败",
            style = MaterialTheme.typography.titleSmall.tabular(),
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = if (message.isBlank() || message.contains("://")) stringResource(R.string.reader_image_failed) else message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
            maxLines = 3,
        )
        RavenPrimaryButton(
            text = "重试本页",
            onClick = onRetry,
            modifier = Modifier.testTag("reader_retry_page"),
            size = RavenButtonSize.Medium,
            variant = RavenPrimaryButtonVariant.Cta,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            leadingIcon = RavenIcons.Outlined.Refresh,
        )
    }
}
