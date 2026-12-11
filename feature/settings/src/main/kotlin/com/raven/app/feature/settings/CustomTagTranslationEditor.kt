@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.model.TagTranslationEntry

@Composable
internal fun TranslationEditorActions(
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
    onSave: (rawSlug: String, namespace: String, chineseName: String) -> Unit,
    rawSlug: String,
    namespace: String,
    chineseName: String,
    canSave: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (onDelete != null) {
            SettingsSecondaryButton(
                text = "删除",
                destructive = true,
                onClick = onDelete,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tag_dictionary_editor_delete_button"),
            )
        } else {
            SettingsSecondaryButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
        }
        SettingsPrimaryButton(
            text = "保存译名",
            enabled = canSave,
            onClick = { onSave(rawSlug, namespace, chineseName) },
            modifier = Modifier
                .weight(1f)
                .testTag("tag_dictionary_editor_save_button"),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomTagTranslationEditorSheet(
    editing: TagTranslationEntry?,
    onDismiss: () -> Unit,
    onSave: (rawSlug: String, namespace: String, chineseName: String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var rawSlug by remember(editing) { mutableStateOf(editing?.rawSlug.orEmpty()) }
    var namespace by remember(editing) { mutableStateOf(editing?.namespace.orEmpty()) }
    var chineseName by remember(editing) { mutableStateOf(editing?.chineseName.orEmpty()) }

    val canSave = rawSlug.trim().isNotEmpty() && chineseName.trim().isNotEmpty()

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (editing == null) "新增自定义译名" else "编辑自定义译名",
        subtitle = "自定义译名拥有最高优先级，保存后立即在全局标签与搜索联想生效",
        modifier = Modifier.testTag("tag_dictionary_editor_sheet"),
    ) {
        RavenSheetContentColumn {
            SettingsTextField(
                value = rawSlug,
                onValueChange = { rawSlug = it },
                modifier = Modifier.testTag("tag_dictionary_input_slug"),
                options = SettingsTextFieldOptions(
                    label = "英文标签（必填）",
                    placeholder = "例如：stockings 或 big breasts",
                    supportingText = "支持空格、下划线或连字符，自动归一化匹配",
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                ),
            )
            SettingsTextField(
                value = namespace,
                onValueChange = { namespace = it },
                modifier = Modifier.testTag("tag_dictionary_input_namespace"),
                options = SettingsTextFieldOptions(
                    label = "命名空间（可选）",
                    placeholder = "例如：female、male、parody、artist",
                    supportingText = "留空则对所有命名空间的同名标签生效",
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                ),
            )
            SettingsTextField(
                value = chineseName,
                onValueChange = { chineseName = it },
                modifier = Modifier.testTag("tag_dictionary_input_chinese"),
                options = SettingsTextFieldOptions(
                    label = "中文译名（必填）",
                    placeholder = "例如：丝袜",
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (canSave) onSave(rawSlug, namespace, chineseName)
                        },
                    ),
                ),
            )

            TranslationEditorActions(onDelete, onDismiss, onSave, rawSlug, namespace, chineseName, canSave)
        }
    }
}
