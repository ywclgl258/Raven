package com.raven.app.feature.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteId

@Composable
internal fun BoxScope.ReaderThumbBadges(pageNumber: Int, isCurrent: Boolean, isBookmarked: Boolean) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(5.dp)
            .clip(RavenShapes.BadgeShape)
            .background(if (isCurrent) colors.crimson else colors.badgeBackdrop)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = pageNumber.toString(),
            style = RavenTabularTextStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = colors.inkPrimary,
        )
    }

    if (isBookmarked) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(5.dp)
                .size(18.dp)
                .clip(CircleShape)
                .background(colors.badgeBackdrop),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = RavenIcons.Filled.Bookmark,
                contentDescription = "已加书签",
                tint = colors.crimson,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

@Composable
internal fun ReaderThumbnailPlaceholder(pageNumber: Int) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = RavenIcons.AutoMirrored.MenuBook,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "P$pageNumber",
                style = RavenTabularTextStyle,
                color = colors.inkSecondary,
            )
        }
    }
}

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
    val remoteThumbUrl = pageMeta?.thumbUrl?.takeIf(String::isNotBlank)
        ?: pageMeta?.imageUrl?.takeIf { it.isNotBlank() && (!offlineOnly || siteId.isLocal) }
        ?: ""

    var localThumb by remember(pageNumber, loadedBitmap, remoteThumbUrl) {
        mutableStateOf<Bitmap?>(loadedBitmap)
    }

    LaunchedEffect(pageNumber, remoteThumbUrl, loadedBitmap) {
        if (loadedBitmap != null) {
            localThumb = loadedBitmap
        } else if (remoteThumbUrl.isBlank() || offlineOnly) {
            localThumb = onLoadThumbnailBitmap(pageNumber, 320)
        }
    }

    val safeCoverMode = LocalSafeCoverMode.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.72f)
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
        val activeBitmap = localThumb
        when {
            activeBitmap != null && !safeCoverMode -> {
                val imageBitmap = remember(activeBitmap) { activeBitmap.asImageBitmap() }
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "第 $pageNumber 页",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            remoteThumbUrl.isNotBlank() -> {
                RavenImage(
                    url = remoteThumbUrl,
                    siteId = siteId,
                    contentDescription = "第 $pageNumber 页",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> {
                ReaderThumbnailPlaceholder(pageNumber)
            }
        }
    }
}
