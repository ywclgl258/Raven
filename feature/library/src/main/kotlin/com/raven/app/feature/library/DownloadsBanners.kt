package com.raven.app.feature.library


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularLargeTextStyle
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.media.download.BatchEnqueueProgress
import com.raven.app.core.media.reader.OfflineUpscaleProgress

/** 下载页横幅层：网络策略提示、批量进度与消息横幅。从 `DownloadsScreen.kt` 拆出，包名与 `testTag` 契约不变。 */
@Composable
internal fun DownloadsNetworkPolicyBanners(
    uiState: DownloadsUiState,
    horizontalPadding: Dp = 16.dp,
) {
    if (!uiState.networkPolicy.isConnected) {
        LibraryFeedbackBanner(
            message = "当前无网络连接，下载任务将在恢复连接后自动继续",
            tone = RavenStatusTone.WARNING,
            modifier = Modifier.padding(horizontal = horizontalPadding),
        )
    } else if (uiState.networkPolicy.unmeteredOnly && uiState.networkPolicy.isMetered) {
        LibraryFeedbackBanner(
            message = "当前为移动计费网络，已按「仅 Wi-Fi 下载」策略暂停传输",
            tone = RavenStatusTone.WARNING,
            modifier = Modifier.padding(horizontal = horizontalPadding),
        )
    }
}

@Composable
internal fun DownloadsBatchProgressBanner(
    progress: BatchEnqueueProgress,
    onCancel: () -> Unit,
    onDismiss: (() -> Unit)? = null,
    horizontalPadding: Dp = 16.dp,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .ravenCardSurface()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (progress.isRunning) {
                    "正在批量加入下载（${progress.processed} / ${progress.total}）"
                } else {
                    "批量加入完成（成功 ${progress.added} / ${progress.total}）"
                },
                style = RavenTabularLargeTextStyle,
                color = colors.inkPrimary,
                modifier = Modifier.weight(1f),
            )
            if (progress.isRunning) {
                RavenTextButton(
                    text = "取消",
                    onClick = onCancel,
                    size = RavenButtonSize.Small,
                    tone = RavenTextButtonTone.Error,
                )
            } else if (onDismiss != null) {
                RavenTextButton(
                    text = "关闭",
                    onClick = onDismiss,
                    size = RavenButtonSize.Small,
                    tone = RavenTextButtonTone.Neutral,
                )
            }
        }
        if (progress.total > 0) {
            RavenLinearProgress(
                progress = { (progress.processed.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f) },
                color = colors.crimson,
                trackColor = colors.surface3,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (progress.errors.isNotEmpty()) {
            Text(
                text = progress.errors.take(2).joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
        }
    }
}

@Composable
internal fun DownloadsUpscaleProgressBanner(
    progress: OfflineUpscaleProgress,
    onCancel: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .ravenCardSurface()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = buildString {
                    append("离线超分 ")
                    append("${progress.processedPages}/${progress.totalPages} 页")
                    if (progress.currentTitle.isNotBlank()) append(" · ${progress.currentTitle}")
                    if (progress.failedPages > 0) append(" · 失败 ${progress.failedPages}")
                },
                style = RavenTabularLargeTextStyle,
                color = colors.inkPrimary,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (progress.isRunning) {
                RavenTextButton(
                    text = "取消",
                    onClick = onCancel,
                    size = RavenButtonSize.Small,
                    tone = RavenTextButtonTone.Error,
                )
            }
        }
        RavenLinearProgress(
            progress = {
                if (progress.totalPages > 0) {
                    progress.processedPages.toFloat() / progress.totalPages.toFloat()
                } else {
                    0f
                }
            },
            color = colors.crimson,
            trackColor = colors.surface3,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
