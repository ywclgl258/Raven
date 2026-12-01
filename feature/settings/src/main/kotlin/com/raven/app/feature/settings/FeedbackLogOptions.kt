@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenSheetDetent
import com.raven.app.core.designsystem.component.RavenStaggeredReveal
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun DiagnosticLogOptions(
    uiState: FeedbackUiState,
    onIncludeLogChange: (Boolean) -> Unit,
    onVerboseChange: (Boolean) -> Unit,
    onOpenLogPreview: () -> Unit,
) {
    RavenStaggeredReveal(index = 2) {
        RavenGroupedSection(
            title = "诊断日志",
            footer = "诊断报告包含应用事件、错误、崩溃栈和匿名站点错误统计。",
        ) {
            RavenGroupedSwitchRow(
                title = "附带诊断日志",
                subtitle = if (uiState.logBytes > 0L) {
                    "约 ${RavenFormatters.formatByteSize(uiState.logBytes)}" +
                        if (uiState.hasCrashRecord) "，含上次崩溃记录" else ""
                } else {
                    "当前还没有可上传的日志"
                },
                icon = RavenIcons.Outlined.BugReport,
                checked = uiState.includeLog,
                enabled = !uiState.isSubmitting,
                onCheckedChange = onIncludeLogChange,
                modifier = Modifier.testTag("feedback_include_log"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "记录详细日志",
                subtitle = "仅本次运行有效：记录更多调试事件，便于复现播放、下载与网络问题",
                checked = uiState.verboseLogging,
                enabled = !uiState.isSubmitting,
                onCheckedChange = onVerboseChange,
                modifier = Modifier.testTag("feedback_verbose_log"),
            )
            val lastError = uiState.lastErrorSummary
            if (!lastError.isNullOrBlank()) {
                RavenGroupedDivider()
                RavenGroupedRow(
                    title = "最近一次错误",
                    subtitle = lastError,
                    subtitleMaxLines = 3,
                    modifier = Modifier.testTag("feedback_last_error"),
                )
            }
            RavenGroupedDivider()
            RavenGroupedRow(
                title = "查看脱敏诊断日志预览",
                subtitle = if (uiState.isLoadingLogPreview) {
                    "正在生成脱敏快照…"
                } else {
                    "上传前可核对日志内容（Cookie、口令与令牌已打码）"
                },
                icon = RavenIcons.Outlined.Description,
                showChevron = true,
                enabled = !uiState.isSubmitting && !uiState.isLoadingLogPreview,
                onClick = onOpenLogPreview,
                modifier = Modifier.testTag("feedback_preview_log_row"),
            )
        }
    }
}

@Composable
internal fun FeedbackLogPreview(
    colors: RavenExtendedColors,
    uiState: FeedbackUiState,
    onDismissLogPreview: () -> Unit,
) {
    val previewText = uiState.logPreviewText
    if (previewText != null) {
        RavenBottomSheet(
            onDismissRequest = onDismissLogPreview,
            detent = RavenSheetDetent.Large,
            title = "脱敏诊断日志预览",
            subtitle = "仅包含应用事件、异常摘要与匿名统计，不含任何账号或 Cookie",
            modifier = Modifier.testTag("feedback_log_preview_sheet"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = colors.inkPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp)
                        .clip(RavenShapes.CardShape)
                        .background(colors.surface2)
                        .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
                        .padding(12.dp),
                )
                SettingsPrimaryButton(
                    text = "关闭预览",
                    onClick = onDismissLogPreview,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
