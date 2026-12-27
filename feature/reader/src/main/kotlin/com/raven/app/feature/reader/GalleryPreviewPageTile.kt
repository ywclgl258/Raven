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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularSmallStrongTextStyle
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException

@Composable
internal fun BoxScope.PreviewPageBadges(pageNumber: Int, isCurrentPage: Boolean, isBookmarked: Boolean) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(5.dp)
            .clip(RavenShapes.BadgeShape)
            .background(if (isCurrentPage) colors.crimsonFill else colors.badgeBackdrop)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = pageNumber.toString(),
            style = RavenTabularSmallStrongTextStyle,
            color = if (isCurrentPage) colors.onCrimsonFill else colors.inkPrimary,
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
internal fun PreviewPageTile(
    siteId: SiteId,
    pageNumber: Int,
    page: GalleryPage?,
    offlineOnly: Boolean,
    loadPreview: suspend (Int) -> Bitmap?,
    isCurrentPage: Boolean,
    isBookmarked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val pageWidth = page?.width
    val pageHeight = page?.height
    val ratio = if (pageWidth != null && pageHeight != null && pageWidth > 0 && pageHeight > 0) {
        RavenFormatters.clampAspectRatio(pageWidth.toFloat() / pageHeight.toFloat(), defaultRatio = 0.72f)
    } else {
        0.72f
    }

    Box(
        modifier = modifier
            .aspectRatio(ratio)
            .clip(RavenShapes.ControlShape)
            .background(colors.surface1)
            .border(
                width = if (isCurrentPage) 2.dp else 0.5.dp,
                color = if (isCurrentPage) colors.crimsonFill else colors.hairline,
                shape = RavenShapes.ControlShape,
            )
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        GalleryPagePreview(siteId, pageNumber, page, offlineOnly, loadPreview)
        PreviewPageBadges(pageNumber, isCurrentPage, isBookmarked)
    }
}

@Composable
internal fun GalleryPagePreview(
    siteId: SiteId,
    pageNumber: Int,
    page: GalleryPage?,
    offlineOnly: Boolean,
    loadPreview: suspend (Int) -> Bitmap?,
) {
    val thumbUrl = page?.previewUrl().takeUnless { offlineOnly || siteId.isLocal }
    val fallback = @Composable {
        key(siteId, pageNumber, page, offlineOnly) {
            ResolvedPagePreview(pageNumber, loadPreview)
        }
    }
    if (!thumbUrl.isNullOrBlank()) {
        RavenImage(
            url = thumbUrl,
            siteId = siteId,
            contentDescription = "第 $pageNumber 页",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            errorContent = fallback,
        )
    } else if (!LocalSafeCoverMode.current) {
        fallback()
    }
}

// A reader-only URL or scrambled page cannot be handed directly to Coil.
internal fun GalleryPage.previewUrl(): String? =
    thumbUrl?.takeIf(String::isNotBlank)
        ?: imageUrl.takeIf { it.isNotBlank() && unscrambleSeed.isNullOrBlank() && stripCount == 0 }

@Composable
private fun ResolvedPagePreview(pageNumber: Int, loadPreview: suspend (Int) -> Bitmap?) {
    val colors = LocalRavenColors.current
    val bitmap by produceState<Bitmap?>(null) {
        value = try {
            loadPreview(pageNumber)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w("GalleryPreview", "Page $pageNumber unavailable (${error.javaClass.simpleName})")
            null
        }
    }
    val image = bitmap
    if (image != null) {
        Image(image.asImageBitmap(), "第 $pageNumber 页", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(listOf(colors.surface2, colors.surface1)),
                ),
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
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "P$pageNumber",
                    style = RavenTabularTextStyle,
                    color = colors.inkSecondary,
                )
            }
        }
    }
}
