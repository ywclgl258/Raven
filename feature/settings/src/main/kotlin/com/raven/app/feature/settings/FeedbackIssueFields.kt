@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun FeedbackIssueFields(
    uiState: FeedbackUiState,
    onSelectCategory: (FeedbackCategory) -> Unit,
    onTitleChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onContactChange: (String) -> Unit,
) {
    RavenGroupedSection(
        title = "问题类型",
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            maxItemsInEachRow = 3,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FeedbackCategory.entries.forEach { category ->
                RavenFilterChip(
                    label = category.label,
                    modifier = Modifier.weight(1f),
                    selected = uiState.category == category,
                    enabled = !uiState.isSubmitting,
                    onClick = { onSelectCategory(category) },
                )
            }
        }
    }
    RavenGroupedSection(title = "描述") {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingsTextField(
                value = uiState.title,
                onValueChange = onTitleChange,
                modifier = Modifier.testTag("feedback_title"),
                options = SettingsTextFieldOptions(
                    label = "标题",
                    placeholder = "一句话说明发生了什么",
                    supportingText = "${uiState.title.length} / $FEEDBACK_TITLE_LIMIT 字 · 至少 $FEEDBACK_MIN_TITLE_LENGTH 字",
                    enabled = !uiState.isSubmitting,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                ),
            )
            SettingsTextField(
                value = uiState.body,
                onValueChange = onBodyChange,
                modifier = Modifier.testTag("feedback_body"),
                options = SettingsTextFieldOptions(
                    label = "复现步骤或建议",
                    placeholder = "站点、操作、预期结果和实际结果",
                    supportingText = "${uiState.body.length} / $FEEDBACK_BODY_LIMIT 字 · 至少 $FEEDBACK_MIN_BODY_LENGTH 字",
                    enabled = !uiState.isSubmitting,
                    singleLine = false,
                    minLines = 5,
                    maxLines = 10,
                ),
            )
            SettingsTextField(
                value = uiState.contact,
                onValueChange = onContactChange,
                modifier = Modifier.testTag("feedback_contact"),
                options = SettingsTextFieldOptions(
                    label = "联系方式（可选）",
                    enabled = !uiState.isSubmitting,
                    placeholder = "邮箱或其他方便回复的方式",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                ),
            )
        }
    }
}

@Composable
internal fun FeedbackSubmit(
    colors: RavenExtendedColors,
    uiState: FeedbackUiState,
    onSubmit: () -> Unit,
    onStartNewFeedback: () -> Unit,
) {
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
            leadingIcon = RavenIcons.Outlined.UploadFile.takeUnless { sent },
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
