package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryAuditState(
    state: IntegrityAuditDialogState,
    onRepair: () -> Unit,
) {
    val colors = LocalRavenColors.current
    when {
        state.isChecking -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenCircularProgress(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = colors.crimson,
                )
                Text(
                    text = "正在逐页校验已下载文件…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
        }

        !state.errorMessage.isNullOrBlank() -> {
            LibraryFeedbackBanner(
                message = state.errorMessage,
                tone = RavenStatusTone.ERROR,
            )
        }

        state.audit != null -> {
            val audit = state.audit
            RavenGroupedSection(title = "校验报告") {
                LibraryMorphGroupedRow(
                    title = "整体状态",
                    value = if (audit.isComplete) "完整无损" else "发现缺页或损坏",
                    glyph = if (audit.isComplete) RavenMorphIcons.Verified else RavenMorphIcons.Build,
                    iconTint = if (audit.isComplete) colors.success else colors.warning,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(title = "总页数", value = "${audit.totalPages} 页")
                RavenGroupedDivider()
                RavenGroupedRow(title = "完好页", value = "${audit.validPages.size} 页")
                RavenGroupedDivider()
                RavenGroupedRow(title = "缺失页", value = "${audit.missingPages.size} 页")
                RavenGroupedDivider()
                RavenGroupedRow(title = "损坏页", value = "${audit.corruptPages.size} 页")
                RavenGroupedDivider()
                RavenGroupedRow(title = "已占空间", value = RavenFormatters.formatByteSize(audit.totalBytes))
            }

            if (!audit.isComplete) {
                RavenPrimaryButton(
                    text = if (state.isRepairing) {
                            "正在提交修复…"
                        } else {
                            "修复缺失与损坏页 (${audit.missingPages.size + audit.corruptPages.size} 页)"
                        },
                    onClick = onRepair,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("download_repair_button"),
                    enabled = !state.isRepairing,
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryIntegrityAuditSheet(
    state: IntegrityAuditDialogState,
    onRepair: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "完整性检查与修复",
        subtitle = state.item.title,
        modifier = Modifier.testTag("download_integrity_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            GalleryAuditState(state, onRepair)
        }
    }
}
