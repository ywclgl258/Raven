package com.raven.app.feature.reader

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.tabular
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
        modifier = Modifier.padding(24.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.5.dp,
            color = colors.crimson,
            trackColor = colors.surface3,
        )
        Text(
            text = "P$pageNumber",
            style = RavenTabularTextStyle,
            color = colors.inkTertiary,
        )
    }
}

@Composable
internal fun ReaderPageErrorCard(
    pageNumber: Int,
    message: String,
    onRetry: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .padding(horizontal = 24.dp, vertical = 16.dp)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.BrokenImage,
            contentDescription = null,
            tint = colors.error,
            modifier = Modifier.size(26.dp),
        )
        Text(
            text = "第 $pageNumber 页加载失败",
            style = MaterialTheme.typography.titleSmall.tabular(),
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
            maxLines = 3,
        )
        RavenPrimaryButton(
            text = "重试",
            onClick = onRetry,
            size = RavenButtonSize.Small,
            variant = RavenPrimaryButtonVariant.Cta,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            leadingIcon = Icons.Rounded.Refresh,
        )
    }
}
