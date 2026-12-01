package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.SitePlugin

@Composable
internal fun SingleSiteVideoResults(
    uiState: SearchUiState,
    activePlugin: SitePlugin?,
    navigator: BrowseNavigator,
    onLoadMore: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onAtTopChange: ((Boolean) -> Unit)?,
    activeSite: SiteDescriptor,
) {
    val siteWatchMap = remember(uiState.watchProgressMap, activeSite.id) {
        val prefix = "${activeSite.id.value}:"
        uiState.watchProgressMap
            .filterKeys { it.startsWith(prefix) }
            .mapKeys { it.key.removePrefix(prefix) }
    }
    ExploreVideoGrid(
        items = uiState.singleSiteItems,
        watchProgressMap = siteWatchMap,
        isLoadingMore = uiState.singleSiteLoadingMore,
        paginationError = uiState.singleSitePaginationError,
        hasMore = uiState.singleSiteHasMore,
        currentPage = 1,
        scrollResetKey = Triple(activeSite.id, uiState.submittedQuery, uiState.sort),
        onItemClick = { navigator.openSearchResultItem(activePlugin, it) },
        onItemLongClick = onItemLongClick,
        onLoadNextPage = onLoadMore,
        onAtTopChange = onAtTopChange,
    )
}

@Composable
internal fun SingleSiteGalleryResults(
    uiState: SearchUiState,
    activePlugin: SitePlugin?,
    navigator: BrowseNavigator,
    onLoadMore: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onAtTopChange: ((Boolean) -> Unit)?,
    activeSite: SiteDescriptor,
) {
    val siteReadMap = remember(uiState.readingProgressMap, activeSite.id) {
        val prefix = "${activeSite.id.value}:"
        uiState.readingProgressMap
            .filterKeys { it.startsWith(prefix) }
            .mapKeys { it.key.removePrefix(prefix) }
    }
    ExploreGalleryGrid(
        siteId = activeSite.id,
        items = uiState.singleSiteItems,
        readingProgressMap = siteReadMap,
        isLoadingMore = uiState.singleSiteLoadingMore,
        paginationError = uiState.singleSitePaginationError,
        hasMore = uiState.singleSiteHasMore,
        currentPage = 1,
        scrollResetKey = Triple(activeSite.id, uiState.submittedQuery, uiState.sort),
        onItemClick = { navigator.openSearchResultItem(activePlugin, it) },
        onItemLongClick = onItemLongClick,
        onLoadNextPage = onLoadMore,
        onAtTopChange = onAtTopChange,
    )
}

@Composable
internal fun SingleSiteResultsError(
    uiState: SearchUiState,
    navigator: BrowseNavigator,
    onRetry: () -> Unit,
    activeSite: SiteDescriptor,
) {
    val canVerifyChallenge =
        com.raven.app.core.model.SiteCapability.CHALLENGE_VERIFICATION in activeSite.capabilities
    RavenErrorState(
        message = uiState.singleSiteError ?: "搜索失败",
        onRetry = onRetry,
        secondaryActionLabel = if (canVerifyChallenge) "打开安全验证" else null,
        onSecondaryActionClick = if (canVerifyChallenge) {
            { navigator.openSiteChallenge(activeSite.id) }
        } else null,
    )
}

@Composable
internal fun SingleSiteEmptyResults(
    uiState: SearchUiState,
    navigator: BrowseNavigator,
    onLoadMore: () -> Unit,
    activeSite: SiteDescriptor,
) {
    if (uiState.singleSiteFilteredOutCount > 0 && uiState.singleSiteHasMore) {
        FilteredEmptyWithMoreState(
            filteredOutCount = uiState.singleSiteFilteredOutCount,
            isLoadingMore = uiState.singleSiteLoadingMore,
            onLoadNextPage = onLoadMore,
            onManageBlockedTerms = { navigator.openBlockedTerms(activeSite.id) },
        )
    } else {
        RavenEmptyState(
            title = "没有找到匹配结果",
            message = "可尝试更换关键词、放宽高级筛选或切换到跨站搜索。",
            icon = RavenIcons.Outlined.Search,
        )
    }
}

/** 搜索结果主体：单站结果、加载态与跨站结果分组。 */
@Composable
internal fun SingleSiteResultsBody(
    uiState: SearchUiState,
    activePlugin: SitePlugin?,
    navigator: BrowseNavigator,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onAtTopChange: ((Boolean) -> Unit)? = null,
) {
    val activeSite = uiState.activeSite ?: return
    var tagNoticeDismissed by rememberSaveable(activeSite.id.value) { mutableStateOf(false) }

    val singleStage = when {
        uiState.singleSiteAuthRequired -> "auth"
        uiState.singleSiteLoading && uiState.singleSiteItems.isEmpty() -> "loading"
        uiState.singleSiteError != null && uiState.singleSiteItems.isEmpty() -> "error"
        uiState.singleSiteItems.isEmpty() -> "empty"
        uiState.singleSiteIsDirectory -> "directory"
        activeSite.primaryKind == MediaKind.VIDEO -> "video"
        else -> "gallery"
    }
    Column(modifier = Modifier.fillMaxSize()) {
        if (uiState.showLimitedTagBlockNotice && !tagNoticeDismissed) {
            LimitedTagBlockNoticeBanner(
                onDismiss = { tagNoticeDismissed = true },
            )
        }
        RavenContentCrossfade(
            targetState = singleStage,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { stage ->
            when (stage) {
                "auth" -> {
                    BrowseAuthGateCard(
                        site = activeSite,
                        detailMessage = uiState.singleSiteError,
                        onOpenAccount = { navigator.openSiteAccount(activeSite.id) },
                        onRefreshStatus = onRetry,
                    )
                }
                "loading" -> {
                    SearchActiveLoadingState(subtitle = "正在检索 ${activeSite.shortName}…") {
                        ExploreLoadingGrid(isVideo = activeSite.primaryKind == MediaKind.VIDEO)
                    }
                }
                "error" -> {
                    SingleSiteResultsError(uiState, navigator, onRetry, activeSite)
                }
                "empty" -> {
                    SingleSiteEmptyResults(uiState, navigator, onLoadMore, activeSite)
                }
                "directory" -> {
                    SingleSiteDirectoryResults(
                        uiState = uiState,
                        siteDisplayName = activeSite.displayName,
                        activePlugin = activePlugin,
                        navigator = navigator,
                        onLoadMore = onLoadMore,
                        onAtTopChange = onAtTopChange,
                    )
                }
                "video" -> {
                    SingleSiteVideoResults(
                        uiState, activePlugin, navigator, onLoadMore, onItemLongClick, onAtTopChange,
                        activeSite,
                    )
                }
                else -> {
                    SingleSiteGalleryResults(
                        uiState, activePlugin, navigator, onLoadMore, onItemLongClick, onAtTopChange,
                        activeSite,
                    )
                }
            }
        }
    }
}
