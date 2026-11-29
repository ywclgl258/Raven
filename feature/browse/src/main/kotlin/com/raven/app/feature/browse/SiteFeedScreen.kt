package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenLanguageBar
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.SitePlugin
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun SiteFeedScreen(
    route: RavenRoute.SiteFeed,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    viewModel: SiteFeedViewModel = koinViewModel(
        key = "site_feed_${route.siteId}_${route.section}_${route.category}_${route.query}_${route.scope}",
        parameters = { parametersOf(route) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shelves by viewModel.shelfPickerShelves.collectAsStateWithLifecycle()
    val inspectedShelfIds by viewModel.inspectedShelfIds.collectAsStateWithLifecycle()
    val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()

    SiteFeedScreenContent(
        uiState = uiState,
        plugin = viewModel.plugin,
        navigator = navigator,
        onSelectSort = viewModel::selectSort,
        onSelectLanguage = viewModel::selectLanguage,
        onToggleSubscribe = viewModel::toggleSubscription,
        onRefresh = viewModel::refresh,
        onLoadNextPage = viewModel::loadNextPage,
        onToggleWatchLater = viewModel::toggleWatchLater,
        onSaveBrowsePosition = viewModel::saveBrowsePosition,
        shelves = shelves,
        selectedShelfIds = inspectedShelfIds,
        onInspectShelfTarget = viewModel::inspectShelfTarget,
        onToggleShelfMembership = viewModel::setShelfMembership,
        onCreateShelfAndAdd = viewModel::createShelfAndAdd,
        favoriteKeys = favoriteKeys,
        downloadStates = downloadStates,
        onToggleFavorite = viewModel::toggleFavorite,
        onDownloadMedia = viewModel::downloadMedia,
        actionMessage = actionMessage,
        onDismissActionMessage = viewModel::clearActionMessage,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteFeedScreenContent(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    onSelectSort: (FeedSort) -> Unit,
    onSelectLanguage: (ComicLanguage) -> Unit,
    onToggleSubscribe: () -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    onToggleWatchLater: (MediaItem) -> Unit,
    onSaveBrowsePosition: (workId: String, throughPage: Int) -> Unit,
    modifier: Modifier = Modifier,
    favoriteKeys: Set<String> = emptySet(),
    downloadStates: Map<String, MediaCardDownloadState> = emptyMap(),
    onToggleFavorite: ((MediaItem) -> Unit)? = null,
    onDownloadMedia: ((MediaItem) -> Unit)? = null,
    actionMessage: String? = null,
    onDismissActionMessage: () -> Unit = {},
    shelves: List<ShelfWithSummary> = emptyList(),
    selectedShelfIds: Set<String> = emptySet(),
    onInspectShelfTarget: (MediaItem?) -> Unit = {},
    onToggleShelfMembership: (shelfId: String, item: MediaItem, add: Boolean) -> Unit = { _, _, _ -> },
    onCreateShelfAndAdd: (name: String, item: MediaItem) -> Unit = { _, _ -> },
) {
    val colors = LocalRavenColors.current
    val pullState = rememberPullToRefreshState()
    var showSortSheet by rememberSaveable { mutableStateOf(false) }
    var actionTargetItem by remember { mutableStateOf<MediaItem?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("browse_site_feed_screen"),
    ) {
        if (actionMessage != null) {
            BrowseActionMessageBanner(
                message = actionMessage,
                onDismiss = onDismissActionMessage,
            )
        }
        RavenTopBar(
            title = uiState.title,
            subtitle = uiState.subtitle,
            showBottomHairline = !uiState.supportsLanguageFilter && uiState.availableSorts.size <= 1,
            navigationIcon = {
                IconButton(
                    onClick = navigator::navigateBack,
                    modifier = Modifier.testTag("site_feed_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.inkPrimary,
                    )
                }
            },
            actions = {
                if (uiState.canSubscribe) {
                    IconButton(
                        onClick = onToggleSubscribe,
                        modifier = Modifier.testTag("site_feed_subscribe_button"),
                    ) {
                        Icon(
                            imageVector = if (uiState.isSubscribed) {
                                Icons.Outlined.NotificationsActive
                            } else {
                                Icons.Outlined.NotificationsNone
                            },
                            contentDescription = if (uiState.isSubscribed) "取消订阅" else "订阅此标签",
                            tint = if (uiState.isSubscribed) colors.crimson else colors.inkPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                if (uiState.availableSorts.size > 1) {
                    IconButton(
                        onClick = { showSortSheet = true },
                        modifier = Modifier.testTag("site_feed_sort_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = "排序",
                            tint = if (uiState.selectedSort != FeedSort.DEFAULT) colors.crimson else colors.inkPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            },
        )

        if (uiState.supportsLanguageFilter) {
            RavenLanguageBar(
                selected = uiState.comicLanguage,
                onSelected = onSelectLanguage,
                showBottomHairline = uiState.availableSorts.size <= 1,
            )
        }

        if (uiState.availableSorts.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
            ) {
                RavenFilterChipRow(
                    items = uiState.availableSorts,
                    selectedItem = if (uiState.selectedSort == FeedSort.DEFAULT) {
                        uiState.availableSorts.firstOrNull()
                    } else {
                        uiState.selectedSort
                    },
                    labelProvider = { it.displayLabel() },
                    onItemSelected = onSelectSort,
                    keyProvider = { it.name },
                    contentPadding = PaddingValues(horizontal = 16.dp),
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        }

        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = onRefresh,
            state = pullState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = uiState.isRefreshing,
                    containerColor = colors.surface2,
                    color = colors.crimson,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val site = uiState.site
            val feedStage = when {
                site == null -> "no_site"
                uiState.authGateRequired -> "auth"
                uiState.isLoading && uiState.items.isEmpty() -> "loading"
                uiState.errorMessage != null && uiState.items.isEmpty() -> "error"
                uiState.items.isEmpty() -> "empty"
                uiState.effectiveMediaKind == MediaKind.VIDEO -> "video"
                else -> "gallery"
            }
            RavenContentCrossfade(targetState = feedStage) { stage ->
                when (stage) {
                    "no_site" -> {
                        RavenEmptyState(
                            title = "站点不可用",
                            message = "未找到对应站点插件。",
                        )
                    }
                    "auth" -> {
                        val activeSite = site ?: return@RavenContentCrossfade
                        BrowseAuthGateCard(
                            site = activeSite,
                            detailMessage = uiState.errorMessage,
                            onOpenAccount = { navigator.openSiteAccount(activeSite.id) },
                            onRefreshStatus = onRefresh,
                        )
                    }
                    "loading" -> {
                        ExploreLoadingGrid(isVideo = uiState.effectiveMediaKind == MediaKind.VIDEO)
                    }
                    "error" -> {
                        RavenErrorState(
                            message = uiState.errorMessage ?: "加载失败，请重试",
                            onRetry = onRefresh,
                        )
                    }
                    "empty" -> {
                        RavenEmptyState(
                            title = "暂无列表内容",
                            message = "当前分类或标签下没有匹配作品。",
                            actionLabel = "重新加载",
                            onActionClick = onRefresh,
                        )
                    }
                    "video" -> {
                        ExploreVideoGrid(
                            items = uiState.items,
                            watchProgressMap = uiState.watchProgressMap,
                            isLoadingMore = uiState.isLoadingMore,
                            paginationError = uiState.paginationErrorMessage,
                            hasMore = uiState.hasMore,
                            currentPage = uiState.currentPage,
                            onItemClick = { navigator.openSearchResultItem(plugin, it) },
                            onItemLongClick = { actionTargetItem = it },
                            onLoadNextPage = onLoadNextPage,
                            onSaveBrowsePosition = onSaveBrowsePosition,
                        )
                    }
                    else -> {
                        val activeSite = site ?: return@RavenContentCrossfade
                        ExploreGalleryGrid(
                            siteId = activeSite.id,
                            items = uiState.items,
                            readingProgressMap = uiState.readingProgressMap,
                            isLoadingMore = uiState.isLoadingMore,
                            paginationError = uiState.paginationErrorMessage,
                            hasMore = uiState.hasMore,
                            currentPage = uiState.currentPage,
                            onItemClick = { navigator.openSearchResultItem(plugin, it) },
                            onItemLongClick = { actionTargetItem = it },
                            onLoadNextPage = onLoadNextPage,
                            onSaveBrowsePosition = onSaveBrowsePosition,
                        )
                    }
                }
            }
            BrowseRefreshFeedback(
                errorMessage = uiState.errorMessage.takeUnless { uiState.items.isEmpty() || uiState.authGateRequired },
                onRetry = onRefresh,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (showSortSheet) {
        RavenBottomSheet(
            onDismissRequest = { showSortSheet = false },
            title = "排序方式",
        ) {
            RavenGroupedSection {
                uiState.availableSorts.forEachIndexed { idx, sort ->
                    if (idx > 0) RavenGroupedDivider()
                    val selected = uiState.selectedSort == sort ||
                        (uiState.selectedSort == FeedSort.DEFAULT && idx == 0)
                    RavenGroupedRow(
                        title = sort.displayLabel(),
                        trailingContent = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "已选中",
                                    tint = colors.crimson,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            onSelectSort(sort)
                            showSortSheet = false
                        },
                    )
                }
            }
        }
    }

    MediaCardActionAndShelfHost(
        targetItem = actionTargetItem,
        watchLaterKeys = uiState.watchLaterKeys,
        shelves = shelves,
        selectedShelfIds = selectedShelfIds,
        onInspectShelfTarget = onInspectShelfTarget,
        onDismiss = { actionTargetItem = null },
        onOpen = { navigator.openSearchResultItem(plugin, it) },
        onToggleWatchLater = onToggleWatchLater,
        onToggleShelfMembership = onToggleShelfMembership,
        onCreateShelfAndAdd = onCreateShelfAndAdd,
        onSearchSimilar = { slug ->
            navigator.openSearch(
                initialQuery = slug,
                crossSite = false,
                sourceSiteId = uiState.site?.id,
            )
        },
        favoriteKeys = favoriteKeys,
        onToggleFavorite = onToggleFavorite,
        downloadStateByKey = downloadStates,
        onDownload = onDownloadMedia,
    )
}
