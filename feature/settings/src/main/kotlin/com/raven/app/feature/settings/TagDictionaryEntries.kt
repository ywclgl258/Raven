package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.TagTranslationEntry
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

internal fun LazyListScope.dictionaryEditorHeader(
    colors: RavenExtendedColors,
    uiState: TagDictionaryUiState,
    onEdit: (TagTranslationEntry?) -> Unit,
) {
    item(key = "tag_dict_custom_controls") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "自定义中文译名",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                )
                Text(
                    text = if (uiState.searchQuery.isBlank()) {
                        "优先使用你添加的译名"
                    } else {
                        "筛选中：${uiState.searchQuery}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
            SettingsPrimaryButton(
                text = "新增",
                icon = RavenIcons.Outlined.Add,
                onClick = {
                    onEdit(null)
                },
                modifier = Modifier.testTag("tag_dictionary_add_custom_button"),
            )
        }
    }
}

internal fun LazyListScope.customTranslations(
    colors: RavenExtendedColors,
    uiState: TagDictionaryUiState,
    onEdit: (TagTranslationEntry?) -> Unit,
    onDelete: (TagTranslationEntry) -> Unit,
) {
    if (uiState.customEntries.isEmpty()) {
        item(key = "tag_dict_custom_empty") {
            RavenEmptyState(
                title = if (uiState.searchQuery.isBlank()) "暂无自定义中文译名" else "未找到匹配的自定义译名",
                message = if (uiState.searchQuery.isBlank()) {
                    "也可以在作品详情页长按标签，选择「编辑中文译名」。译名会随加密备份迁移。"
                } else {
                    "没有包含「${uiState.searchQuery}」的自定义译名条目。"
                },
                icon = RavenIcons.Outlined.Translate,
            )
        }
    } else {
        item(key = "tag_dict_custom_list") {
            RavenGroupedSection(
                title = "自定义中文译名（${uiState.customEntries.size} / ${uiState.totalCustomCount}）",
                footer = "点按译名可编辑或删除。",
            ) {
                uiState.customEntries.forEachIndexed { idx, entry ->
                    if (idx > 0) RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = entry.chineseName,
                        subtitle = entry.qualifiedSlug,
                        icon = RavenIcons.Outlined.Translate,
                        iconTint = colors.crimson,
                        onClick = {
                            onEdit(entry)
                        },
                        trailingContent = {
                            RavenIconButton(
                                onClick = { onDelete(entry) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("tag_dictionary_delete_${entry.qualifiedSlug}"),
                                contentDescription = "删除 ${entry.qualifiedSlug}",
                            ) {
                                Icon(
                                    imageVector = RavenIcons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    tint = colors.error,
                                )
                            }
                        },
                        modifier = Modifier.testTag("tag_dictionary_custom_row_${entry.qualifiedSlug}"),
                    )
                }
            }
        }
    }
}
