package com.raven.app.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.DownloadPosterBadge(
    item: DownloadItem,
    selectionMode: Boolean,
    selected: Boolean,
) {
    val colors = LocalRavenColors.current
    if (selectionMode) {
        Icon(
            imageVector = if (selected) RavenIcons.Filled.CheckCircle else RavenIcons.Outlined.RadioButtonUnchecked,
            contentDescription = if (selected) "已选中" else "未选中",
            tint = if (selected) colors.crimson else colors.inkPrimary,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(7.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(colors.canvas.copy(alpha = 0.72f)),
        )
    } else if (item.pinnedKeep) {
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(7.dp)
                .clip(RavenShapes.PillShape)
                .background(colors.canvas.copy(alpha = 0.78f))
                .border(0.5.dp, colors.crimson.copy(alpha = 0.45f), RavenShapes.PillShape)
                .padding(horizontal = 6.dp, vertical = 3.dp)
                .testTag("download_pinned_badge_${item.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Filled.Lock,
                contentDescription = "已标记保留",
                tint = colors.crimson,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = "保留",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkPrimary,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.DownloadPosterProgress(
    item: DownloadItem,
) {
    val colors = LocalRavenColors.current
    if (item.status != DownloadStatus.COMPLETED) {
        if (item.progressFraction > 0f) {
            RavenCrimsonProgressBar(
                fraction = item.progressFraction,
                trackHeight = 3.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        } else if (item.status == DownloadStatus.DOWNLOADING) {
            RavenLinearProgress(
                color = colors.crimson,
                trackColor = colors.inkPrimary.copy(alpha = 0.22f),
                height = 3.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        }
    }
}

internal fun hasDownloadPosterProgressBar(item: DownloadItem): Boolean =
    item.status != DownloadStatus.COMPLETED &&
        (item.progressFraction > 0f || item.status == DownloadStatus.DOWNLOADING)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadPosterCover(
    item: DownloadItem,
    selectionMode: Boolean,
    selected: Boolean,
    tone: RavenStatusTone,
    onPrimaryClick: () -> Unit,
    onMenuClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val progressBarClearance = if (hasDownloadPosterProgressBar(item)) 3.dp else 0.dp
    // A centered 30dp disc leaves 9dp inside its 48dp target. Let the target use
    // 2dp of the surrounding 6dp card gutter to match the 7dp badge inset.
    val actionGutter = 4.dp
    Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(6.dp)
                .aspectRatio(if (item.kind == DownloadKind.VIDEO) 16f / 9f else 3f / 4f)
                .clip(RavenShapes.ControlShape)
                .background(colors.surface2)
                .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
        ) {
            RavenImage(
                url = item.coverUrl,
                siteId = item.siteId,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, colors.canvas.copy(alpha = 0.72f)),
                        ),
                    ),
            )
            RavenStatusPill(
                text = item.status.displayLabel(),
                tone = tone,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(7.dp),
            )
            DownloadPosterBadge(item, selectionMode, selected)
            DownloadPosterProgress(item)
        }
        if (!selectionMode) {
            DownloadPosterActions(
                item = item,
                onPrimaryClick = onPrimaryClick,
                onMenuClick = onMenuClick,
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = actionGutter, bottom = actionGutter + progressBarClearance),
            )
        }
    }
}
