package com.raven.app.shared.browse.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.raven.app.shared.browse.image.RavenSiteCoverImage
import com.raven.app.shared.browse.model.BrowseCardItem
import com.raven.app.shared.browse.model.BrowseFilterState
import com.raven.app.shared.browse.model.BrowseSiteTab
import com.raven.app.shared.browse.state.BrowseUiState
import com.raven.app.shared.designsystem.component.LocalRavenBreakpointSpec
import com.raven.app.shared.designsystem.component.RavenEmptyState
import com.raven.app.shared.designsystem.component.RavenErrorState
import com.raven.app.shared.designsystem.component.RavenFilterChip
import com.raven.app.shared.designsystem.component.RavenIconButton
import com.raven.app.shared.designsystem.component.RavenLoadingIndicator
import com.raven.app.shared.designsystem.component.RavenMediaPosterCard
import com.raven.app.shared.designsystem.component.RavenSearchPill
import com.raven.app.shared.designsystem.component.RavenSecondaryButton
import com.raven.app.shared.designsystem.component.RavenSectionHeader
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.component.RavenTopBar
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.RavenWindowWidthClass

/** Callbacks wired into [BrowseScreen] from the host shell or navigation graph. */
data class BrowseActions(
    val onSelectSite: (String) -> Unit,
    val onQueryChange: (String) -> Unit,
    val onSubmitSearch: () -> Unit,
    val onApplyFilter: (BrowseFilterState) -> Unit,
    val onClearFilters: () -> Unit,
    val onOpenFilterSheet: () -> Unit,
    val onDismissFilterSheet: () -> Unit,
    val onRefresh: () -> Unit,
    val onRetry: () -> Unit,
    val onLoadNextPage: () -> Unit,
    val onItemClick: (BrowseCardItem) -> Unit,
    val onToggleFavorite: (BrowseCardItem) -> Unit,
)

/**
 * Responsive HarmonyOS v5.0 browse screen adapting poster columns via [LocalRavenBreakpointSpec]
 * (`COMPACT=2`, `MEDIUM=3`, `EXPANDED=4`, `LARGE=5`). Combines header + search inline on wider
 * screens to maximize gallery viewport.
 */
@Composable
fun BrowseScreen(
    state: BrowseUiState,
    imageLoader: ImageLoader,
    actions: BrowseActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val breakpoint = LocalRavenBreakpointSpec.current
    val isCompact = breakpoint.widthClass == RavenWindowWidthClass.COMPACT
    val columns = resolveBrowseColumns(breakpoint.widthClass)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        BrowseHeaderBar(state = state, isCompact = isCompact, actions = actions)
        if (isCompact) {
            RavenSearchPill(
                value = state.filter.query,
                onValueChange = actions.onQueryChange,
                onSubmit = actions.onSubmitSearch,
                placeholder = "搜索标题、作者或标签",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = breakpoint.marginDp, vertical = RavenSpacing.Tight),
            )
        }
        SiteTabStrip(
            sites = state.sites,
            activeSiteId = state.activeSiteId,
            horizontalMargin = breakpoint.marginDp,
            onSelectSite = actions.onSelectSite,
        )
        BrowseBodyContent(
            state = state,
            imageLoader = imageLoader,
            columns = columns,
            margin = breakpoint.marginDp,
            gutter = breakpoint.gutterDp,
            bottomInset = if (isCompact) 96.dp else RavenSpacing.PageBottom,
            actions = actions,
            modifier = Modifier.weight(1f),
        )
    }

    if (state.filterSheetOpen) {
        BrowseFilterSheet(
            currentFilter = state.filter,
            availableSorts = state.availableSorts,
            availableTags = state.availableTags,
            onApply = actions.onApplyFilter,
            onClear = actions.onClearFilters,
            onDismiss = actions.onDismissFilterSheet,
        )
    }
}

private fun resolveBrowseColumns(widthClass: RavenWindowWidthClass): Int = when (widthClass) {
    RavenWindowWidthClass.COMPACT -> 2
    RavenWindowWidthClass.MEDIUM -> 3
    RavenWindowWidthClass.EXPANDED -> 4
    RavenWindowWidthClass.LARGE -> 5
}

@Composable
private fun BrowseHeaderBar(
    state: BrowseUiState,
    isCompact: Boolean,
    actions: BrowseActions,
) {
    RavenTopBar(
        title = state.activeSite?.name ?: "浏览",
        subtitle = state.activeSite?.primaryKind?.label,
        largeTitle = true,
        middleContent = if (!isCompact) {
            {
                RavenSearchPill(
                    value = state.filter.query,
                    onValueChange = actions.onQueryChange,
                    onSubmit = actions.onSubmitSearch,
                    placeholder = "搜索标题、作者或标签",
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = 420.dp),
                )
            }
        } else {
            null
        },
        actions = {
            if (state.isIncognito) {
                RavenStatusPill(text = "无痕", tone = RavenStatusTone.WARNING)
            }
            RavenIconButton(
                icon = RavenIcons.Filter,
                contentDescription = "筛选",
                onClick = actions.onOpenFilterSheet,
            )
            RavenIconButton(
                icon = RavenIcons.Refresh,
                contentDescription = "刷新",
                onClick = actions.onRefresh,
            )
        },
    )
}

@Composable
private fun SiteTabStrip(
    sites: List<BrowseSiteTab>,
    activeSiteId: String?,
    horizontalMargin: Dp,
    onSelectSite: (String) -> Unit,
) {
    if (sites.isEmpty()) return
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = horizontalMargin, vertical = RavenSpacing.Tight),
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        items(items = sites, key = { it.id }, contentType = { "site-chip" }) { site ->
            RavenFilterChip(
                label = site.name,
                selected = site.id == activeSiteId,
                leadingIcon = if (site.isIncognito) RavenIcons.Incognito else null,
                onClick = { onSelectSite(site.id) },
            )
        }
    }
}

@Composable
private fun BrowseBodyContent(
    state: BrowseUiState,
    imageLoader: ImageLoader,
    columns: Int,
    margin: Dp,
    gutter: Dp,
    bottomInset: Dp,
    actions: BrowseActions,
    modifier: Modifier = Modifier,
) {
    val error = state.errorMessage
    when {
        state.isLoading && state.items.isEmpty() && state.sections.isEmpty() -> {
            Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                RavenLoadingIndicator(label = "正在加载")
            }
        }
        error != null && state.items.isEmpty() && state.sections.isEmpty() -> {
            Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                RavenErrorState(title = "加载失败", message = error, onRetry = actions.onRetry)
            }
        }
        state.isEmpty -> {
            Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                RavenEmptyState(
                    title = "暂无内容",
                    message = if (state.filter.hasActiveFilters) "尝试调整搜索关键词或筛选条件" else "当前站点暂无可展示内容",
                    icon = RavenIcons.Search,
                    actionLabel = if (state.filter.hasActiveFilters) "清除筛选" else "刷新",
                    onAction = if (state.filter.hasActiveFilters) actions.onClearFilters else actions.onRefresh,
                )
            }
        }
        else -> {
            BrowseGrid(
                state = state,
                imageLoader = imageLoader,
                columns = columns,
                margin = margin,
                gutter = gutter,
                bottomInset = bottomInset,
                actions = actions,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun BrowseGrid(
    state: BrowseUiState,
    imageLoader: ImageLoader,
    columns: Int,
    margin: Dp,
    gutter: Dp,
    bottomInset: Dp,
    actions: BrowseActions,
    modifier: Modifier = Modifier,
) {
    val showSections = state.sections.isNotEmpty() && !state.filter.hasActiveFilters
    val extraItems = remember(state.sections, state.items, showSections) {
        if (!showSections) {
            emptyList()
        } else {
            val renderedKeys = state.sections.flatMapTo(HashSet()) { section ->
                section.items.map { it.compositeKey }
            }
            state.items.filter { it.compositeKey !in renderedKeys }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            start = margin,
            end = margin,
            top = RavenSpacing.Inline,
            bottom = bottomInset,
        ),
        horizontalArrangement = Arrangement.spacedBy(gutter),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        if (showSections) {
            state.sections.forEach { section ->
                item(
                    key = "header-${section.id}",
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = "section-header",
                ) {
                    RavenSectionHeader(title = section.title, subtitle = section.subtitle)
                }
                browsePosterItems(section.items, imageLoader, actions, keyPrefix = "${section.id}:")
            }
            if (extraItems.isNotEmpty()) {
                browsePosterItems(extraItems, imageLoader, actions)
            }
        } else {
            browsePosterItems(state.items, imageLoader, actions)
        }
        if (state.hasMore || state.isLoadingMore) {
            item(
                key = "pagination-footer",
                span = { GridItemSpan(maxLineSpan) },
                contentType = "footer",
            ) {
                PaginationFooter(
                    isLoadingMore = state.isLoadingMore,
                    onLoadNextPage = actions.onLoadNextPage,
                )
            }
        }
    }
}

private fun LazyGridScope.browsePosterItems(
    items: List<BrowseCardItem>,
    imageLoader: ImageLoader,
    actions: BrowseActions,
    keyPrefix: String = "",
) {
    items(
        items = items,
        key = { "$keyPrefix${it.compositeKey}" },
        contentType = { "poster" },
    ) { item ->
        BrowsePosterTile(
            item = item,
            imageLoader = imageLoader,
            onClick = { actions.onItemClick(item) },
            onToggleFavorite = { actions.onToggleFavorite(item) },
        )
    }
}

@Composable
private fun BrowsePosterTile(
    item: BrowseCardItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenMediaPosterCard(
        title = item.title,
        subtitle = item.subtitle.ifBlank { null },
        badgeText = item.badgeText,
        footerBadgeText = item.footerBadgeText,
        onClick = onClick,
        trailingAction = {
            RavenIconButton(
                icon = if (item.isFavorited) RavenIcons.Favorite else RavenIcons.FavoriteBorder,
                contentDescription = if (item.isFavorited) "取消收藏" else "收藏",
                tint = if (item.isFavorited) colors.brandText else colors.inkTertiary,
                onClick = onToggleFavorite,
            )
        },
    ) {
        RavenSiteCoverImage(
            request = item.toImageRequest(),
            contentDescription = item.title,
            imageLoader = imageLoader,
            modifier = Modifier.matchParentSize(),
        )
    }
}

@Composable
private fun PaginationFooter(
    isLoadingMore: Boolean,
    onLoadNextPage: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = RavenSpacing.Item),
        contentAlignment = Alignment.Center,
    ) {
        if (isLoadingMore) {
            RavenLoadingIndicator(label = "加载更多")
        } else {
            RavenSecondaryButton(text = "加载更多", onClick = onLoadNextPage)
        }
    }
}
