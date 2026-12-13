package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.designsystem.theme.ravenCardSurface

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.duplicateScanSummary(
    colors: RavenExtendedColors,
    uiState: DuplicateScannerUiState,
    onRescan: () -> Unit,
    onCancelScan: () -> Unit,
) {
    if (!uiState.isScanning && (uiState.report == null && !uiState.errorMessage.isNullOrBlank() ||
        uiState.report != null && uiState.scannedBooks == 0)
    ) return
    item(key = "duplicate_hero_summary") {
        val screenTones = duplicateScreenTones(uiState)
        val groupTone = if (uiState.groups.isNotEmpty()) RavenStatusTone.WARNING else RavenStatusTone.SUCCESS
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .ravenCardSurface()
                .padding(16.dp)
                .testTag("duplicate_scanner_hero_card"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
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
                    tone = resolveStatusTone(groupTone, screenTones),
                    icon = statusIconFor(groupTone),
                )
            }

            if (uiState.isScanning) {
                RavenLinearProgress(
                    color = colors.crimson,
                    trackColor = colors.surface3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenStatusPill(text = "已扫描 ${uiState.scannedBooks} 本")
                RavenStatusPill(text = "SHA-256 校验 ${uiState.hashedCandidates} 本")
            }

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

internal fun LazyListScope.duplicateScanStatus(
    uiState: DuplicateScannerUiState,
    onRescan: () -> Unit,
) {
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
                tone = resolveStatusTone(RavenStatusTone.ERROR, duplicateScreenTones(uiState)),
                icon = statusIconFor(RavenStatusTone.ERROR),
                announceChanges = true,
            )
        }
    }

    if (!uiState.isScanning && uiState.report != null && uiState.groups.isEmpty()) {
        item(key = "duplicate_empty_state") {
            val empty = uiState.scannedBooks == 0
            RavenEmptyState(
                title = if (empty) "暂无可检查的漫画" else "未发现重复漫画",
                message = if (empty) "下载完整漫画或导入本地漫画后，可在这里检查重复文件。"
                else "已检查 ${uiState.scannedBooks} 本完整下载和本地导入的漫画。",
                icon = if (empty) RavenIcons.Outlined.Folder else RavenIcons.Outlined.CheckCircle,
            )
        }
    }
}
