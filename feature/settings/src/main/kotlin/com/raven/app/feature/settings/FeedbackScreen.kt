package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenSheetDetent
import com.raven.app.core.designsystem.component.RavenStaggeredReveal
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import org.koin.androidx.compose.koinViewModel

@Composable
fun FeedbackScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: FeedbackViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refreshDiagnostics() }
    FeedbackScreenContent(
        uiState = uiState,
        onBack = navigator::navigateBack,
        onSelectCategory = viewModel::selectCategory,
        onTitleChange = viewModel::updateTitle,
        onBodyChange = viewModel::updateBody,
        onContactChange = viewModel::updateContact,
        onIncludeLogChange = viewModel::setIncludeLog,
        onVerboseChange = viewModel::setVerboseLogging,
        onSubmit = viewModel::submit,
        onOpenLogPreview = viewModel::openLogPreview,
        onDismissLogPreview = viewModel::dismissLogPreview,
        onStartNewFeedback = viewModel::startNewFeedback,
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FeedbackScreenContent(
    uiState: FeedbackUiState,
    onBack: () -> Unit,
    onSelectCategory: (FeedbackCategory) -> Unit,
    onTitleChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onContactChange: (String) -> Unit,
    onIncludeLogChange: (Boolean) -> Unit,
    onVerboseChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenLogPreview: () -> Unit = {},
    onDismissLogPreview: () -> Unit = {},
    onStartNewFeedback: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .navigationBarsPadding()
            .imePadding()
            .testTag("feedback_screen"),
    ) {
        RavenTopBar(
            title = "反馈问题",
            subtitle = "发送到官网后台，可附带诊断日志",
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("feedback_back_button")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.inkPrimary)
                }
            },
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .imeNestedScroll()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("feedback_list"),
        ) {
            RavenStaggeredReveal(index = 0) {
                RavenGroupedSection(
                    title = "问题类型",
                    footer = "不会上传账号、Cookie 或备份。日志中的口令、Cookie 与令牌会在设备上先打码。",
                ) {
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FeedbackCategory.entries.forEach { category ->
                            RavenFilterChip(
                                label = category.label,
                                selected = uiState.category == category,
                                enabled = !uiState.isSubmitting,
                                onClick = { onSelectCategory(category) },
                            )
                        }
                    }
                }
            }
            RavenStaggeredReveal(index = 1) {
                RavenGroupedSection(title = "描述") {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsTextField(
                            value = uiState.title,
                            onValueChange = onTitleChange,
                            label = "标题",
                            placeholder = "一句话说明发生了什么",
                            supportingText = "${uiState.title.length} / $FEEDBACK_TITLE_LIMIT 字 · 至少 $FEEDBACK_MIN_TITLE_LENGTH 字",
                            enabled = !uiState.isSubmitting,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier.testTag("feedback_title"),
                        )
                        SettingsTextField(
                            value = uiState.body,
                            onValueChange = onBodyChange,
                            label = "复现步骤或建议",
                            placeholder = "站点、操作、预期结果和实际结果",
                            supportingText = "${uiState.body.length} / $FEEDBACK_BODY_LIMIT 字 · 至少 $FEEDBACK_MIN_BODY_LENGTH 字",
                            enabled = !uiState.isSubmitting,
                            singleLine = false,
                            minLines = 5,
                            maxLines = 10,
                            modifier = Modifier.testTag("feedback_body"),
                        )
                        SettingsTextField(
                            value = uiState.contact,
                            onValueChange = onContactChange,
                            label = "联系方式（可选）",
                            enabled = !uiState.isSubmitting,
                            placeholder = "邮箱或其他方便回复的方式",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.testTag("feedback_contact"),
                        )
                    }
                }
            }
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
                        icon = Icons.Outlined.BugReport,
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
                        icon = Icons.Outlined.Description,
                        showChevron = true,
                        enabled = !uiState.isSubmitting && !uiState.isLoadingLogPreview,
                        onClick = onOpenLogPreview,
                        modifier = Modifier.testTag("feedback_preview_log_row"),
                    )
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                val sent = uiState.acceptedId != null
                uiState.errorMessage?.let { error ->
                    Text(text = error, color = colors.error, style = MaterialTheme.typography.bodyMedium)
                }
                RavenPrimaryButton(
                    text = when {
                        uiState.isSubmitting -> "正在发送"
                        sent -> "已发送 ${uiState.acceptedId}"
                        uiState.errorMessage != null && uiState.hasValidDescription -> "重试发送"
                        else -> "发送反馈"
                    },
                    onClick = onSubmit,
                    enabled = !uiState.isSubmitting && !sent,
                    loading = uiState.isSubmitting,
                    success = sent,
                    leadingIcon = Icons.Outlined.UploadFile.takeUnless { sent },
                    modifier = Modifier.fillMaxWidth().testTag("feedback_submit"),
                )
                if (sent) {
                    SettingsSecondaryButton(
                        text = "提交新的反馈",
                        onClick = onStartNewFeedback,
                        modifier = Modifier.fillMaxWidth().testTag("feedback_new_button"),
                    )
                }
            }
        }
    }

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
