package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularSmallStrongTextStyle
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.GalleryPage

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
    siteId: com.raven.app.core.model.SiteId,
    pageNumber: Int,
    page: GalleryPage?,
    isCurrentPage: Boolean,
    isBookmarked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val thumbUrl = page?.thumbUrl?.takeIf(String::isNotBlank)
        ?: page?.imageUrl?.takeIf(String::isNotBlank)
        ?: ""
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
        if (thumbUrl.isNotBlank()) {
            RavenImage(
                url = thumbUrl,
                siteId = siteId,
                contentDescription = "第 $pageNumber 页",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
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

        // Bottom-end tabular page badge
        PreviewPageBadges(pageNumber, isCurrentPage, isBookmarked)
    }
}
