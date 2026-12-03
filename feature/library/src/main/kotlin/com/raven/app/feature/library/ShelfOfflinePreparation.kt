package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenDangerButton
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfEnqueueProgress(
    batchProgress: com.raven.app.core.media.download.BatchEnqueueProgress,
) {
    val colors = LocalRavenColors.current
    if (batchProgress.isRunning || batchProgress.processed > 0) {
        RavenGroupedSection(title = "批量加入进度") {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val fraction = if (batchProgress.total > 0) {
                    (batchProgress.processed.toFloat() / batchProgress.total.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                RavenLinearProgress(
                    progress = { fraction },
                    color = colors.crimson,
                    trackColor = colors.surface3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "已处理 ${batchProgress.processed} / ${batchProgress.total} · 成功加入 ${batchProgress.added} 项",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                )
                if (batchProgress.errors.isNotEmpty()) {
                    Text(
                        text = batchProgress.errors.take(3).joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfPreparationActions(
    summary: OfflinePreparationSummary,
    batchProgress: com.raven.app.core.media.download.BatchEnqueueProgress,
    onEnqueueMissing: () -> Unit,
    onCancelBatch: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (batchProgress.isRunning) {
            RavenDangerButton(
                text = "取消批量加入",
                onClick = onCancelBatch,
                modifier = Modifier.weight(1f),
                outlined = true,
                maxLines = 2,
            )
        } else {
            RavenSecondaryButton(
                text = "查看离线下载",
                onClick = onOpenDownloads,
                modifier = Modifier.weight(1f),
                variant = RavenSecondaryButtonVariant.Surface1,
                maxLines = 2,
            )
        }

        RavenPrimaryButton(
            text = when {
                summary.missingItems.isNotEmpty() -> "下载缺失 (${summary.missingItems.size})"
                summary.fileOnlyAudioCount > 0 -> "暂无可批量下载的作品"
                else -> "全部已覆盖"
            },
            onClick = onEnqueueMissing,
            modifier = Modifier
                .weight(1f)
                .testTag("shelf_offline_enqueue_button"),
            enabled = summary.missingItems.isNotEmpty() && !batchProgress.isRunning,
            variant = RavenPrimaryButtonVariant.Cta,
            maxLines = 2,
        )
    }
}

/**
 * Single-screen Offline Preparation `RavenBottomSheet` showing ready/queued/missing summary
 * and one-tap batch download via `DownloadCoordinator.enqueueBatch`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfOfflinePreparationSheet(
    summary: OfflinePreparationSummary,
    batchProgress: com.raven.app.core.media.download.BatchEnqueueProgress,
    onEnqueueMissing: () -> Unit,
    onCancelBatch: () -> Unit,
    onOpenDownloads: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "离线准备",
        subtitle = "统计当前筛选结果的离线就绪情况，支持一键批量缓存",
        modifier = Modifier.testTag("shelf_offline_prep_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RavenGroupedSection(title = "离线状态总览") {
                RavenGroupedRow(
                    title = "已就绪（可离线打开）",
                    value = "${summary.readyItems.size} 项",
                    icon = RavenIcons.Filled.CloudDone,
                    iconTint = colors.success,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "下载队列中",
                    value = "${summary.queuedItems.size} 项",
                    icon = RavenIcons.Outlined.CloudDownload,
                    iconTint = colors.warning,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "尚未缓存",
                    value = "${summary.missingItems.size} 项",
                    icon = RavenIcons.Outlined.RadioButtonUnchecked,
                    iconTint = colors.inkSecondary,
                )
                if (summary.fileOnlyAudioCount > 0) {
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "在作品页保存音轨",
                        subtitle = "音轨保存为文件，不进入离线下载队列",
                        value = "${summary.fileOnlyAudioCount} 项",
                        icon = RavenIcons.Outlined.Download,
                    )
                }
            }

            ShelfEnqueueProgress(batchProgress)

            ShelfPreparationActions(
                summary, batchProgress, onEnqueueMissing, onCancelBatch, onOpenDownloads,
            )
        }
    }
}
