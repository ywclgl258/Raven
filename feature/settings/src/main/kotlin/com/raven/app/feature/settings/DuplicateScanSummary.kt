package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

internal fun LazyListScope.duplicateScanSummary(
    colors: RavenExtendedColors,
    uiState: DuplicateScannerUiState,
    onRescan: () -> Unit,
    onCancelScan: () -> Unit,
) {
    item(key = "duplicate_hero_summary") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RavenShapes.CardShape)
                .background(colors.surface1)
                .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
                .padding(16.dp)
                .testTag("duplicate_scanner_hero_card"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (uiState.isScanning) "正在扫描全部本地与已下载整本…" else "可释放重复空间",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                    )
                    Text(
                        text = RavenFormatters.formatByteSize(uiState.totalReclaimableBytes),
                        style = MaterialTheme.typography.headlineMedium.tabular(),
                        color = if (uiState.totalReclaimableBytes > 0L) colors.crimson else colors.inkPrimary,
                    )
                }
                RavenStatusPill(
                    text = "${uiState.groups.size} 组重复",
                    tone = if (uiState.groups.isNotEmpty()) RavenStatusTone.WARNING else RavenStatusTone.SUCCESS,
                    icon = RavenIcons.Outlined.FileCopy,
                )
            }

            if (uiState.isScanning) {
                RavenLinearProgress(
                    color = colors.crimson,
                    trackColor = colors.surface3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenStatusPill(text = "已扫描 ${uiState.scannedBooks} 本")
                RavenStatusPill(text = "SHA-256 校验 ${uiState.hashedCandidates} 本")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (uiState.isScanning) {
                    SettingsSecondaryButton(
                        text = "停止扫描",
                        onClick = onCancelScan,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    SettingsPrimaryButton(
                        text = "重新全盘扫描",
                        icon = RavenIcons.Outlined.Refresh,
                        onClick = onRescan,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("duplicate_scanner_start_button"),
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.duplicateScanStatus(
    uiState: DuplicateScannerUiState,
    onRescan: () -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val feedback = uiState.feedbackMessage
    if (!feedback.isNullOrBlank()) {
        item(key = "duplicate_feedback_banner") {
            SettingsNoticeBanner(
                message = feedback,
                tone = RavenStatusTone.SUCCESS,
                action = {
                    RavenTextButton(
                        text = "知道了",
                        onClick = onDismissFeedback,
                        size = RavenButtonSize.Small,
                        tone = RavenTextButtonTone.Primary,
                    )
                },
            )
        }
    }

    val errMsg = uiState.errorMessage
    if (!errMsg.isNullOrBlank() && uiState.report == null) {
        item(key = "duplicate_error_state") {
            RavenErrorState(
                title = "扫描失败",
                message = errMsg,
                onRetry = onRescan,
            )
        }
    } else if (!errMsg.isNullOrBlank()) {
        item(key = "duplicate_error_banner") {
            SettingsNoticeBanner(
                title = "操作失败",
                message = errMsg,
                tone = RavenStatusTone.ERROR,
            )
        }
    }

    if (!uiState.isScanning && uiState.report != null && uiState.groups.isEmpty()) {
        item(key = "duplicate_empty_state") {
            RavenEmptyState(
                title = "未发现重复漫画",
                message = "已检查 ${uiState.scannedBooks} 本完整下载与本地导入漫画，所有作品内容指纹均唯一。",
                icon = RavenIcons.Outlined.CheckCircle,
            )
        }
    }
}
