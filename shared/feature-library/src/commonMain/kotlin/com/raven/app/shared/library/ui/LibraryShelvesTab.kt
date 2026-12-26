package com.raven.app.shared.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.raven.app.shared.designsystem.component.RavenBottomSheet
import com.raven.app.shared.designsystem.component.RavenEmptyState
import com.raven.app.shared.designsystem.component.RavenIconButton
import com.raven.app.shared.designsystem.component.RavenListItem
import com.raven.app.shared.designsystem.component.RavenPrimaryButton
import com.raven.app.shared.designsystem.component.RavenSectionHeader
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.component.RavenSurfaceCard
import com.raven.app.shared.designsystem.component.RavenSwitchRow
import com.raven.app.shared.designsystem.component.RavenTagBadge
import com.raven.app.shared.designsystem.component.RavenTextField
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.tabular
import com.raven.app.shared.library.model.ShelfSummary
import com.raven.app.shared.library.model.SmartShelfRule
import com.raven.app.shared.library.state.LibraryUiState

/** Manual shelves tab highlighting protected `watch-later` shelf and hidden-shelf toggle. */
@Composable
internal fun ShelvesTabContent(
    state: LibraryUiState,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item {
            RavenSectionHeader(
                title = "自定义书架",
                subtitle = "${state.shelves.size} 个书架",
                actionLabel = "新建书架",
                onAction = { actions.onSetCreateShelfSheet(true) },
            )
        }
        items(state.shelves, key = { it.id }) { shelf ->
            ShelfCard(
                shelf = shelf,
                isHidden = shelf.id in state.hiddenShelfIds,
                onToggleHidden = { actions.onToggleHiddenShelf(shelf.id, it) },
                onRequestDelete = { actions.onRequestDeleteShelf(shelf) },
            )
        }
    }
}

@Composable
private fun ShelfCard(
    shelf: ShelfSummary,
    isHidden: Boolean,
    onToggleHidden: (Boolean) -> Unit,
    onRequestDelete: () -> Unit,
) {
    RavenSurfaceCard {
        RavenListItem(
            title = shelf.name,
            subtitle = "${shelf.itemCount} 项 · ID: ${shelf.id}",
            leadingIcon = RavenIcons.Folder,
            trailingContent = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (shelf.isProtected) {
                        RavenStatusPill(text = "受保护", tone = RavenStatusTone.BRAND)
                    } else {
                        RavenIconButton(
                            icon = RavenIcons.Delete,
                            contentDescription = "删除书架",
                            onClick = onRequestDelete,
                        )
                    }
                }
            },
        )
        RavenSwitchRow(
            title = "在主列表隐藏",
            subtitle = "开启后通过隐私设置控制可见性",
            checked = isHidden,
            onCheckedChange = onToggleHidden,
        )
    }
}

/** Smart shelves tab displaying rule predicates and live matched counts. */
@Composable
internal fun SmartShelvesTabContent(
    state: LibraryUiState,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item {
            RavenSectionHeader(
                title = "智能书架",
                subtitle = "按站点、类型与关键词自动归类",
                actionLabel = "新建规则",
                onAction = { actions.onSetCreateSmartShelfSheet(true) },
            )
        }
        if (state.smartShelves.isEmpty()) {
            item {
                RavenEmptyState(
                    title = "暂无智能书架规则",
                    message = "创建规则后，收藏夹内匹配的作品会自动汇总到对应书架。",
                    icon = RavenIcons.Filter,
                    actionLabel = "新建规则",
                    onAction = { actions.onSetCreateSmartShelfSheet(true) },
                )
            }
        } else {
            items(state.smartShelves, key = { it.id }) { rule ->
                val matchedCount = state.favorites.count { rule.matches(it) }
                SmartShelfCard(
                    rule = rule,
                    matchedCount = matchedCount,
                    onDelete = { actions.onDeleteSmartShelf(rule.id) },
                )
            }
        }
    }
}

@Composable
private fun SmartShelfCard(
    rule: SmartShelfRule,
    matchedCount: Int,
    onDelete: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val summary = buildString {
        append("站点: ").append(rule.siteId ?: "全部")
        append(" · 类型: ").append(rule.kind ?: "全部")
        if (rule.titleKeyword.isNotBlank()) append(" · 关键词: ").append(rule.titleKeyword)
    }
    RavenSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight)) {
                Text(text = rule.name, style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                Text(text = summary, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenTagBadge(text = "$matchedCount 项", emphasized = matchedCount > 0)
                RavenIconButton(icon = RavenIcons.Delete, contentDescription = "删除规则", onClick = onDelete)
            }
        }
    }
}

@Composable
internal fun CreateShelfSheet(onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    RavenBottomSheet(title = "新建书架", onDismissRequest = onDismiss) {
        RavenTextField(value = name, onValueChange = { name = it }, label = "书架名称", modifier = Modifier.fillMaxWidth())
        RavenPrimaryButton(text = "创建", onClick = { onCreate(name) }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun CreateSmartShelfSheet(
    onCreate: (name: String, siteId: String?, kind: String?, keyword: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var siteId by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("") }
    var keyword by remember { mutableStateOf("") }
    RavenBottomSheet(title = "新建智能书架", onDismissRequest = onDismiss) {
        RavenTextField(value = name, onValueChange = { name = it }, label = "规则名称", modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline), modifier = Modifier.fillMaxWidth()) {
            RavenTextField(value = siteId, onValueChange = { siteId = it }, label = "站点（留空=全部）", modifier = Modifier.weight(1f))
            RavenTextField(value = kind, onValueChange = { kind = it }, label = "类型（留空=全部）", modifier = Modifier.weight(1f))
        }
        RavenTextField(value = keyword, onValueChange = { keyword = it }, label = "标题关键词", modifier = Modifier.fillMaxWidth())
        RavenPrimaryButton(
            text = "保存规则",
            onClick = { onCreate(name, siteId, kind, keyword) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
