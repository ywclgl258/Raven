package com.raven.app.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadPosterActions(
    item: DownloadItem,
    onPrimaryClick: () -> Unit,
    onMenuClick: () -> Unit,
    selectionMode: Boolean,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.groupName.isNotBlank()) {
            RavenStatusPill(text = item.groupName)
        }
        Spacer(modifier = Modifier.weight(1f))
        if (!selectionMode) {
            RavenIconButton(
                onClick = onPrimaryClick,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.surface2),
                contentDescription = item.primaryActionLabel(),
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
                    contentDescription = null,
                    tint = if (item.status == DownloadStatus.COMPLETED) colors.success else colors.inkPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
            RavenIconButton(
                onClick = onMenuClick,
                modifier = Modifier.size(48.dp),
                contentDescription = "更多选项",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.MoreVert,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadPosterDetails(
    item: DownloadItem,
    siteLabel: String,
    onPrimaryClick: () -> Unit,
    onMenuClick: () -> Unit,
    selectionMode: Boolean,
    detailLine: String,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "$siteLabel · ${item.kind.displayLabel()}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (detailLine.isNotEmpty()) {
            Text(
                text = detailLine,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.status == DownloadStatus.RETRY_WAIT) {
            RetryCountdownText(item.retryAtEpochMs)
        } else if (item.status == DownloadStatus.FAILED || (item.status == DownloadStatus.COMPLETED && !item.errorMessage.isNullOrBlank())) {
            val errText = buildString {
                item.errorCategory?.let { append("${it.displayLabel()}：") }
                append(item.errorMessage?.takeIf { it.isNotBlank() } ?: "下载失败")
            }
            Text(
                text = errText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DownloadPosterActions(item, onPrimaryClick, onMenuClick, selectionMode)
    }
}
