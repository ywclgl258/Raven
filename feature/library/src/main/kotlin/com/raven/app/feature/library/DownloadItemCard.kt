package com.raven.app.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun RowScope.DownloadRowDescription(
    item: DownloadItem,
    siteLabel: String,
    tone: RavenStatusTone,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RavenStatusPill(text = item.status.displayLabel(), tone = tone)
            if (item.pinnedKeep) {
                RavenStatusPill(
                    text = "保留",
                    tone = RavenStatusTone.ACCENT,
                    modifier = Modifier.testTag("download_pinned_badge_${item.id}"),
                )
            }
            RavenStatusPill(text = "$siteLabel · ${item.kind.displayLabel()}")
            if (item.groupName.isNotBlank()) {
                RavenStatusPill(text = item.groupName)
            }
        }

        val detailLine = remember(item) { downloadDetailLine(item) }

        if (detailLine.isNotEmpty()) {
            Text(
                text = detailLine,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 1,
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
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DownloadRowContent(
    item: DownloadItem,
    siteLabel: String,
    onPrimaryClick: () -> Unit,
    onMenuClick: () -> Unit,
    selectionMode: Boolean,
    selected: Boolean,
    tone: RavenStatusTone,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            Icon(
                imageVector = if (selected) RavenIcons.Filled.CheckCircle else RavenIcons.Outlined.RadioButtonUnchecked,
                contentDescription = if (selected) "已选中" else "未选中",
                tint = if (selected) colors.crimson else colors.inkSecondary,
                modifier = Modifier.size(22.dp),
            )
        }
        Box(
            modifier = Modifier
                .width(if (item.kind == DownloadKind.VIDEO) 96.dp else 62.dp)
                .height(if (item.kind == DownloadKind.VIDEO) 58.dp else 82.dp)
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
        }

        DownloadRowDescription(item, siteLabel, tone)

        DownloadRowActions(item, onPrimaryClick, onMenuClick, selectionMode)
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DownloadItemCard(
    item: DownloadItem,
    siteLabel: String,
    onPrimaryClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val tone = when (item.status) {
        DownloadStatus.COMPLETED -> RavenStatusTone.SUCCESS
        DownloadStatus.DOWNLOADING -> RavenStatusTone.ACCENT
        DownloadStatus.QUEUED, DownloadStatus.PAUSED, DownloadStatus.RETRY_WAIT -> RavenStatusTone.WARNING
        DownloadStatus.FAILED, DownloadStatus.CANCELLED -> RavenStatusTone.ERROR
    }
    val borderColor = if (selected) colors.crimson else colors.hairline

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(if (selected) colors.crimson.copy(alpha = 0.08f) else colors.surface1)
            .border(if (selected) 1.dp else 0.5.dp, borderColor, RavenShapes.CardShape)
            .ravenSpringPress()
            .combinedClickable(
                role = Role.Button,
                onClickLabel = if (selectionMode) "切换选中" else item.primaryActionLabel(),
                onClick = onPrimaryClick,
                onLongClick = onLongClick,
            )
            .padding(12.dp)
            .testTag("download_card_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DownloadRowContent(
            item, siteLabel, onPrimaryClick, onMenuClick, selectionMode, selected, tone,
        )

        DownloadRowProgress(item)
    }
}
