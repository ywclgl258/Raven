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
                        "点击右上角搜索筛选，或新增自定义译名"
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
                    "点击「新增」或在作品详情页长按任意标签选择「编辑中文译名」，自定义译名将立即生效并可随加密备份迁移。"
                } else {
                    "没有包含「${uiState.searchQuery}」的自定义译名条目。"
                },
                icon = RavenIcons.Outlined.Translate,
                actionLabel = if (uiState.searchQuery.isBlank()) "新增自定义译名" else null,
                onActionClick = if (uiState.searchQuery.isBlank()) {
                    {
                        onEdit(null)
                    }
                } else {
                    null
                },
            )
        }
    } else {
        item(key = "tag_dict_custom_list") {
            RavenGroupedSection(
                title = "自定义中文译名（${uiState.customEntries.size} / ${uiState.totalCustomCount}）",
                footer = "点击条目即可编辑或删除；自定义译名自动覆盖社区词库与内置词典。",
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
