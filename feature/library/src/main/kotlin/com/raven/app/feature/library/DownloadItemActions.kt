package com.raven.app.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DownloadRowActions(
    item: DownloadItem,
    onPrimaryClick: () -> Unit,
    onMenuClick: () -> Unit,
    selectionMode: Boolean,
) {
    val colors = LocalRavenColors.current
    if (!selectionMode) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconButton(
                onClick = onPrimaryClick,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.surface2),
            ) {
                Icon(
                    imageVector = when (item.status) {
                        DownloadStatus.COMPLETED -> RavenIcons.Filled.OfflinePin
                        DownloadStatus.DOWNLOADING,
                        DownloadStatus.QUEUED,
                        DownloadStatus.RETRY_WAIT -> RavenIcons.Outlined.Pause
                        DownloadStatus.PAUSED -> RavenIcons.Outlined.PlayArrow
                        DownloadStatus.FAILED,
                        DownloadStatus.CANCELLED -> RavenIcons.Outlined.Refresh
                    },
                    contentDescription = item.primaryActionLabel(),
                    tint = if (item.status == DownloadStatus.COMPLETED) colors.success else colors.inkPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = onMenuClick,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.MoreVert,
                    contentDescription = "更多选项",
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DownloadRowProgress(
    item: DownloadItem,
) {
    val colors = LocalRavenColors.current
    if (item.status != DownloadStatus.COMPLETED) {
        if (item.progressFraction > 0f) {
            RavenCrimsonProgressBar(
                fraction = item.progressFraction,
                trackHeight = 3.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.PillShape),
            )
        } else if (item.status == DownloadStatus.DOWNLOADING) {
            RavenLinearProgress(
                color = colors.crimson,
                trackColor = colors.inkPrimary.copy(alpha = 0.22f),
                height = 3.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.PillShape),
            )
        }
    }
}
