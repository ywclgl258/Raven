package com.raven.app.feature.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSafeCoverBox
import com.raven.app.core.designsystem.component.RavenSafeCoverVisualMode
import com.raven.app.core.designsystem.component.resolveSafeCoverVisualMode
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteId

@Composable
internal fun ReaderThumbnailCell(
    siteId: SiteId,
    pageNumber: Int,
    pageMeta: GalleryPage?,
    loadedBitmap: Bitmap?,
    offlineOnly: Boolean,
    isCurrent: Boolean,
    isBookmarked: Boolean,
    onLoadThumbnailBitmap: suspend (pageNumber: Int, targetSizePx: Int) -> Bitmap?,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.72f)
            .testTag("reader_thumbnail_$pageNumber")
            .semantics { selected = isCurrent }
            .clip(RavenShapes.ControlShape)
            .background(colors.surface1)
            .border(
                width = if (isCurrent) 2.dp else 0.5.dp,
                color = if (isCurrent) colors.crimson else colors.hairline,
                shape = RavenShapes.ControlShape,
            )
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        if (loadedBitmap != null) {
            ReaderPreviewBitmap(loadedBitmap, contentDescription = "第 $pageNumber 页")
        } else {
            GalleryPagePreview(siteId, pageNumber, pageMeta, offlineOnly) { page ->
                onLoadThumbnailBitmap(page, 320)
            }
        }
        PreviewPageBadges(pageNumber, isCurrent, isBookmarked)
    }
}

/** Both the overview and the scrubber use the same local source and Boss Key treatment. */
@Composable
internal fun ReaderPreviewBitmap(bitmap: Bitmap, contentDescription: String?) {
    val mode = resolveSafeCoverVisualMode(LocalSafeCoverMode.current, allowPrivacyBlur = true)
    RavenSafeCoverBox(Modifier.fillMaxSize()) {
        if (mode != RavenSafeCoverVisualMode.OBSIDIAN_MASK) {
            Image(
                bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
