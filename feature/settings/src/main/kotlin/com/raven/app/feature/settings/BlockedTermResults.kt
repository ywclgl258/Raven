@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Icon
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

internal fun LazyListScope.blockedTermResults(
    colors: RavenExtendedColors,
    uiState: BlockedTermsUiState,
    onRemoveTerm: (String) -> Unit,
    isGlobalScope: Boolean,
    siteShortName: String,
    siteDisplayName: String,
    scopeTargetLabel: String,
    filterQuery: String,
    filteredTerms: List<BlockedTermDisplayItem>,
) {
    if (uiState.terms.isEmpty()) {
        item(key = "blocked_terms_empty") {
            RavenEmptyState(
                title = if (isGlobalScope) "暂无全局屏蔽词" else "暂无本站屏蔽词",
                message = "添加标签或关键词后，$scopeTargetLabel 的首页、发现、相关推荐与搜索结果将实时隐藏匹配作品（自动支持中英文等价与服务端排除）。",
                icon = RavenIcons.Outlined.Block,
            )
        }
    } else if (filteredTerms.isEmpty()) {
        item(key = "blocked_terms_filter_empty") {
            RavenEmptyState(
                title = "未找到匹配的屏蔽词",
                message = "没有包含「${filterQuery.trim()}」的屏蔽规则。",
                icon = RavenIcons.Outlined.Search,
            )
        }
    } else {
        item(key = "blocked_terms_list") {
            val countLabel = if (filterQuery.isBlank()) {
                "${uiState.terms.size}"
            } else {
                "${filteredTerms.size} / ${uiState.terms.size}"
            }
            RavenGroupedSection(
                title = if (isGlobalScope) {
                    "全局屏蔽规则（$countLabel）"
                } else {
                    "$siteShortName 屏蔽规则（$countLabel）"
                },
                footer = if (isGlobalScope) {
                    "全局屏蔽规则会与各站点规则自动合并，并在支持排除语法的站点搜索时注入服务端过滤。"
                } else {
                    "单站规则仅影响 $siteDisplayName，并与全局屏蔽规则叠加生效，可随加密备份迁移。"
                },
            ) {
                filteredTerms.forEachIndexed { idx, item ->
                    if (idx > 0) RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = item.term,
                        subtitle = item.localizedHint?.let { "中文含义：$it" },
                        icon = RavenIcons.Outlined.Block,
                        trailingContent = {
                            RavenIconButton(
                                onClick = { onRemoveTerm(item.term) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("blocked_terms_remove_${item.term}"),
                                contentDescription = "移除 ${item.term}",
                            ) {
                                Icon(
                                    imageVector = RavenIcons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    tint = colors.error,
                                )
                            }
                        },
                        modifier = Modifier.testTag("blocked_terms_item_${item.term}"),
                    )
                }
            }
        }
    }
}

internal fun filterBlockedTerms(terms: List<BlockedTermDisplayItem>, query: String): List<BlockedTermDisplayItem> {
    val needle = query.trim().lowercase()
    return if (needle.isEmpty()) {
        terms
    } else {
        terms.filter { item ->
            item.term.lowercase().contains(needle) ||
                item.localizedHint?.lowercase()?.contains(needle) == true
        }
    }
}
