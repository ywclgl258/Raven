package com.raven.app.shared.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.shared.bridge.LibrarySearchHitModel
import com.raven.app.shared.designsystem.component.LocalRavenBreakpointSpec
import com.raven.app.shared.designsystem.component.RavenBottomSheet
import com.raven.app.shared.designsystem.component.RavenDivider
import com.raven.app.shared.designsystem.component.RavenEmptyState
import com.raven.app.shared.designsystem.component.RavenErrorState
import com.raven.app.shared.designsystem.component.RavenFilterChip
import com.raven.app.shared.designsystem.component.RavenIconButton
import com.raven.app.shared.designsystem.component.RavenListItem
import com.raven.app.shared.designsystem.component.RavenLoadingIndicator
import com.raven.app.shared.designsystem.component.RavenModalDialog
import com.raven.app.shared.designsystem.component.RavenPrimaryButton
import com.raven.app.shared.designsystem.component.RavenResponsiveContainer
import com.raven.app.shared.designsystem.component.RavenSearchPill
import com.raven.app.shared.designsystem.component.RavenSectionHeader
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.component.RavenSurfaceCard
import com.raven.app.shared.designsystem.component.RavenTagBadge
import com.raven.app.shared.designsystem.component.RavenTextButton
import com.raven.app.shared.designsystem.component.RavenTextField
import com.raven.app.shared.designsystem.component.RavenTopBar
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.RavenWindowWidthClass
import com.raven.app.shared.library.model.LibraryFavoriteItem
import com.raven.app.shared.library.model.LibraryTab
import com.raven.app.shared.library.state.LibraryStateHolder
import com.raven.app.shared.library.state.LibraryUiState

/** Event callbacks bridging [LibraryScreen] to [LibraryStateHolder]. */
data class LibraryActions(
    val onSelectTab: (LibraryTab) -> Unit = {},
    val onUpdateSearch: (String) -> Unit = {},
    val onSubmitSearch: (String) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onAddFavorite: (title: String, siteId: String, kind: String, targetId: String, url: String) -> Unit = { _, _, _, _, _ -> },
    val onRemoveFavorite: (LibraryFavoriteItem) -> Unit = {},
    val onOpenFavorite: (LibraryFavoriteItem) -> Unit = {},
    val onCreateShelf: (String) -> Unit = {},
    val onRequestDeleteShelf: (com.raven.app.shared.library.model.ShelfSummary) -> Unit = {},
    val onConfirmDeleteShelf: () -> Unit = {},
    val onDismissDeleteShelf: () -> Unit = {},
    val onToggleHiddenShelf: (String, Boolean) -> Unit = { _, _ -> },
    val onCreateSmartShelf: (name: String, siteId: String?, kind: String?, keyword: String) -> Unit = { _, _, _, _ -> },
    val onDeleteSmartShelf: (String) -> Unit = {},
    val onPauseDownload: (String) -> Unit = {},
    val onResumeDownload: (String) -> Unit = {},
    val onRetryDownload: (String) -> Unit = {},
    val onTogglePinnedKeep: (String, Boolean) -> Unit = { _, _ -> },
    val onCleanupCompleted: () -> Unit = {},
    val onInspectCbz: (String) -> Unit = {},
    val onMarkSubscriptionRead: (String) -> Unit = {},
    val onMarkAllSubscriptionsRead: () -> Unit = {},
    val onSetCreateShelfSheet: (Boolean) -> Unit = {},
    val onSetCreateSmartShelfSheet: (Boolean) -> Unit = {},
    val onSetAddFavoriteSheet: (Boolean) -> Unit = {},
    val onClearMessages: () -> Unit = {},
)

/** Stateful entry composable binding [LibraryStateHolder] to [LibraryScreen]. */
@Composable
fun LibraryRoute(
    stateHolder: LibraryStateHolder,
    onOpenFavorite: (LibraryFavoriteItem) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val uiState by stateHolder.state.collectAsState()
    val actions = remember(stateHolder, onOpenFavorite) {
        LibraryActions(
            onSelectTab = stateHolder::selectTab,
            onUpdateSearch = stateHolder::updateSearchQuery,
            onSubmitSearch = stateHolder::submitSearch,
            onRefresh = stateHolder::refresh,
            onAddFavorite = stateHolder::addFavorite,
            onRemoveFavorite = stateHolder::removeFavorite,
            onOpenFavorite = onOpenFavorite,
            onCreateShelf = stateHolder::createShelf,
            onRequestDeleteShelf = stateHolder::requestDeleteShelf,
            onConfirmDeleteShelf = stateHolder::confirmDeleteShelf,
            onDismissDeleteShelf = stateHolder::dismissDeleteShelf,
            onToggleHiddenShelf = stateHolder::toggleHiddenShelf,
            onCreateSmartShelf = stateHolder::createSmartShelf,
            onDeleteSmartShelf = stateHolder::deleteSmartShelf,
            onPauseDownload = stateHolder::pauseDownload,
            onResumeDownload = stateHolder::resumeDownload,
            onRetryDownload = stateHolder::retryDownload,
            onTogglePinnedKeep = stateHolder::toggleDownloadPinnedKeep,
            onCleanupCompleted = stateHolder::cleanupCompletedDownloads,
            onInspectCbz = stateHolder::inspectCbz,
            onMarkSubscriptionRead = stateHolder::markSubscriptionRead,
            onMarkAllSubscriptionsRead = stateHolder::markAllSubscriptionsRead,
            onSetCreateShelfSheet = stateHolder::setCreateShelfSheetVisible,
            onSetCreateSmartShelfSheet = stateHolder::setCreateSmartShelfSheetVisible,
            onSetAddFavoriteSheet = stateHolder::setAddFavoriteSheetVisible,
            onClearMessages = stateHolder::clearMessages,
        )
    }
    LibraryScreen(state = uiState, actions = actions, modifier = modifier)
}

/** Stateless HarmonyOS v5.0 Library workspace supporting all 6 library tabs. */
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
) {
    RavenResponsiveContainer(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            LibraryTopHeader(state = state, actions = actions)
            LibraryTabStrip(activeTab = state.activeTab, onSelectTab = actions.onSelectTab)
            LibraryStatusBanner(state = state, onDismiss = actions.onClearMessages)
            LibraryTabBody(state = state, actions = actions, modifier = Modifier.weight(1f))
        }
    }
    LibraryOverlays(state = state, actions = actions)
}

@Composable
private fun LibraryTopHeader(state: LibraryUiState, actions: LibraryActions) {
    RavenTopBar(
        title = "片库",
        subtitle = "收藏 ${state.stats.favoriteCount} · 未读订阅 ${state.stats.unreadSubscriptionCount}",
        largeTitle = true,
        actions = {
            RavenIconButton(
                icon = RavenIcons.Add,
                contentDescription = "添加收藏",
                onClick = { actions.onSetAddFavoriteSheet(true) },
            )
            RavenIconButton(
                icon = RavenIcons.Refresh,
                contentDescription = "刷新片库",
                onClick = actions.onRefresh,
            )
        },
    )
}

@Composable
private fun LibraryTabStrip(activeTab: LibraryTab, onSelectTab: (LibraryTab) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight),
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(LibraryTab.entries, key = { it.name }) { tab ->
            RavenFilterChip(
                label = tab.label,
                selected = tab == activeTab,
                onClick = { onSelectTab(tab) },
            )
        }
    }
}

@Composable
private fun LibraryStatusBanner(state: LibraryUiState, onDismiss: () -> Unit) {
    val message = state.errorMessage ?: state.statusMessage ?: return
    val tone = if (state.errorMessage != null) RavenStatusTone.ERROR else RavenStatusTone.SUCCESS
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        RavenStatusPill(text = message, tone = tone, modifier = Modifier.weight(1f, fill = false))
        RavenTextButton(text = "知道了", onClick = onDismiss)
    }
}

@Composable
private fun LibraryTabBody(
    state: LibraryUiState,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
) {
    if (state.isLoading && state.favorites.isEmpty() && state.searchHits.isEmpty()) {
        RavenLoadingIndicator(label = "正在同步片库…", modifier = modifier.fillMaxWidth())
        return
    }
    when (state.activeTab) {
        LibraryTab.FAVORITES -> FavoritesTabContent(state = state, actions = actions, modifier = modifier)
        LibraryTab.SHELVES -> ShelvesTabContent(state = state, actions = actions, modifier = modifier)
        LibraryTab.SMART_SHELVES -> SmartShelvesTabContent(state = state, actions = actions, modifier = modifier)
        LibraryTab.DOWNLOADS -> DownloadsTabContent(state = state, actions = actions, modifier = modifier)
        LibraryTab.SUBSCRIPTIONS -> SubscriptionsTabContent(state = state, actions = actions, modifier = modifier)
        LibraryTab.STATS -> LibraryStatsTabContent(stats = state.stats, modifier = modifier)
    }
}

@Composable
private fun FavoritesTabContent(
    state: LibraryUiState,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
) {
    val bottomInset = if (LocalRavenBreakpointSpec.current.widthClass == RavenWindowWidthClass.COMPACT) {
        96.dp
    } else {
        RavenSpacing.PageBottom
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = RavenSpacing.Inline, bottom = bottomInset),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item(key = "search-bar", contentType = "search-bar") {
            RavenSearchPill(
                value = state.searchQuery,
                onValueChange = actions.onUpdateSearch,
                onSubmit = { actions.onSubmitSearch(state.searchQuery) },
                placeholder = "搜索片库标题、作者或关键词",
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (state.errorMessage != null && state.favorites.isEmpty()) {
            item(key = "error-state", contentType = "state") {
                RavenErrorState(title = "加载失败", message = state.errorMessage, onRetry = actions.onRefresh)
            }
        } else if (state.searchQuery.isNotBlank()) {
            item(key = "search-header", contentType = "section-header") {
                RavenSectionHeader(title = "FTS4 检索结果", subtitle = "${state.searchHits.size} 条匹配")
            }
            if (state.searchHits.isEmpty()) {
                item(key = "search-empty", contentType = "state") {
                    RavenEmptyState(title = "未找到匹配内容", message = "换个关键词或尝试中文短词搜索。", icon = RavenIcons.Search)
                }
            } else {
                items(
                    items = state.searchHits,
                    key = { "${it.source}-${it.rowId}" },
                    contentType = { "search-hit" },
                ) { hit -> SearchHitCard(hit) }
            }
        } else {
            item(key = "favorites-header", contentType = "section-header") {
                RavenSectionHeader(
                    title = "全部收藏",
                    subtitle = "${state.favorites.size} 项作品",
                    actionLabel = "添加收藏",
                    onAction = { actions.onSetAddFavoriteSheet(true) },
                )
            }
            if (state.favorites.isEmpty()) {
                item(key = "favorites-empty", contentType = "state") {
                    RavenEmptyState(
                        title = "还没有收藏作品",
                        message = "点击右上角添加收藏，支持 FTS4 全文检索与智能书架。",
                        icon = RavenIcons.FavoriteBorder,
                        actionLabel = "添加收藏",
                        onAction = { actions.onSetAddFavoriteSheet(true) },
                    )
                }
            } else {
                items(
                    items = state.favorites,
                    key = { it.key },
                    contentType = { "favorite" },
                ) { fav ->
                    FavoriteCard(fav = fav, onOpen = { actions.onOpenFavorite(fav) }, onRemove = { actions.onRemoveFavorite(fav) })
                }
            }
        }
    }
}

@Composable
private fun SearchHitCard(hit: LibrarySearchHitModel) {
    val colors = LocalRavenColors.current
    RavenSurfaceCard {
        RavenListItem(
            title = hit.title,
            subtitle = "${hit.siteId} · ${hit.kind} · ${hit.subtitle}",
            leadingIcon = RavenIcons.Search,
            trailingContent = { RavenTagBadge(text = hit.source) },
        )
        if (hit.url.isNotBlank()) {
            RavenDivider()
            Text(text = hit.url, style = MaterialTheme.typography.bodySmall, color = colors.inkTertiary)
        }
    }
}

@Composable
private fun FavoriteCard(fav: LibraryFavoriteItem, onOpen: () -> Unit, onRemove: () -> Unit) {
    RavenSurfaceCard {
        RavenListItem(
            title = fav.title,
            subtitle = "${fav.siteId} · ${fav.kind} · ${fav.targetId}",
            leadingIcon = RavenIcons.Favorite,
            onClick = onOpen,
            trailingContent = {
                Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Tight), verticalAlignment = Alignment.CenterVertically) {
                    RavenTagBadge(text = fav.kind)
                    RavenIconButton(icon = RavenIcons.Delete, contentDescription = "移除收藏", onClick = onRemove)
                }
            },
        )
    }
}

@Composable
private fun LibraryOverlays(state: LibraryUiState, actions: LibraryActions) {
    val deleteTarget = state.confirmDeleteShelf
    if (deleteTarget != null) {
        RavenModalDialog(
            title = "删除书架",
            body = "确定删除「${deleteTarget.name}」吗？书架内作品仍会保留在收藏列表中。",
            confirmLabel = "删除",
            dismissLabel = "取消",
            destructive = true,
            onConfirm = actions.onConfirmDeleteShelf,
            onDismissRequest = actions.onDismissDeleteShelf,
        )
    }
    if (state.showCreateShelfSheet) {
        CreateShelfSheet(onCreate = actions.onCreateShelf, onDismiss = { actions.onSetCreateShelfSheet(false) })
    }
    if (state.showCreateSmartShelfSheet) {
        CreateSmartShelfSheet(onCreate = actions.onCreateSmartShelf, onDismiss = { actions.onSetCreateSmartShelfSheet(false) })
    }
    if (state.showAddFavoriteSheet) {
        AddFavoriteSheet(onSubmit = actions.onAddFavorite, onDismiss = { actions.onSetAddFavoriteSheet(false) })
    }
}

@Composable
private fun AddFavoriteSheet(
    onSubmit: (title: String, siteId: String, kind: String, targetId: String, url: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var siteId by remember { mutableStateOf("ehentai") }
    var kind by remember { mutableStateOf("COMIC") }
    var targetId by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    RavenBottomSheet(title = "添加收藏", onDismissRequest = onDismiss) {
        RavenTextField(value = title, onValueChange = { title = it }, label = "标题", modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline), modifier = Modifier.fillMaxWidth()) {
            RavenTextField(value = siteId, onValueChange = { siteId = it }, label = "站点 ID", modifier = Modifier.weight(1f))
            RavenTextField(value = kind, onValueChange = { kind = it }, label = "类型", modifier = Modifier.weight(1f))
        }
        RavenTextField(value = targetId, onValueChange = { targetId = it }, label = "作品 ID", modifier = Modifier.fillMaxWidth())
        RavenTextField(value = url, onValueChange = { url = it }, label = "链接（可选）", modifier = Modifier.fillMaxWidth())
        RavenPrimaryButton(
            text = "保存收藏",
            onClick = { onSubmit(title, siteId, kind, targetId, url) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
