package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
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
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.flow.filter
import org.koin.androidx.compose.koinViewModel

private enum class ExploreSheetKind {
    NONE,
    CATEGORY,
    SORT,
    LANGUAGE,
    ADVANCED,
    DATE,
    DIRECTORY,
}

/** 发现页顶部双分栏：站点发现（筛选浏览）与猜你喜欢（端侧口味画像推荐）。 */
private enum class ExplorePane(val label: String) {
    DISCOVERY("站点发现"),
    FOR_YOU("猜你喜欢"),
}

/**
 * Explore destination featuring a single-row compact filter bar (Category / Sort / Language /
 * Directory / Refresh), persisted per-site filters with one-tap clear, and adaptive video or
 * comic/photo staggered grids.
 */
@Composable
fun ExploreScreen(
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    viewModel: ExploreViewModel = koinViewModel(),
    recommendationsViewModel: ExploreRecommendationsViewModel = koinViewModel(),
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shelves by viewModel.shelfPickerShelves.collectAsStateWithLifecycle()
    val inspectedShelfIds by viewModel.inspectedShelfIds.collectAsStateWithLifecycle()
    val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    val recommendations by recommendationsViewModel.uiState.collectAsStateWithLifecycle()

    ExploreScreenContent(
        uiState = uiState,
        navigator = navigator,
        recommendations = recommendations,
        onRefreshRecommendations = recommendationsViewModel::refreshRecommendations,
        onAdjustRecommendationTag = recommendationsViewModel::adjustRecommendationTag,
        onRecommendationPaneVisibility = recommendationsViewModel::setTabVisible,
        onOpenRecommendation = { navigator.openMedia(it) },
        onSelectSite = viewModel::selectSite,
        onTogglePinSite = viewModel::togglePinnedSite,
        onReorderPinnedSites = viewModel::reorderPinnedSites,
        onSetDynamicSiteSorting = viewModel::setDynamicSiteSorting,
        onSelectStartupDefaultSite = viewModel::setStartupDefaultSiteId,
        onSelectSection = viewModel::selectSection,
        onSelectSort = viewModel::selectSort,
        onSelectLanguage = viewModel::selectLanguage,
        onClearFilters = viewModel::clearFilters,
        onApplyAdvancedFilters = viewModel::applyAdvancedFilters,
        onResetAdvancedFilters = viewModel::resetAdvancedFilters,
        onApplyDateRange = viewModel::setDateRange,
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
        safeCoverMode = safeCoverMode,
        onToggleSafeCoverMode = onToggleSafeCoverMode,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreScreenContent(
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    recommendations: ExploreRecommendationsUiState = ExploreRecommendationsUiState(),
    onRefreshRecommendations: () -> Unit = {},
    onAdjustRecommendationTag: (TagRef, LibraryTagPreference) -> Unit = { _, _ -> },
    onRecommendationPaneVisibility: (Boolean) -> Unit = {},
    onOpenRecommendation: (MediaItem) -> Unit = {},
    onSelectSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
    onSelectSection: (SiteSectionSpec?) -> Unit,
    onSelectSort: (FeedSort) -> Unit,
    onSelectLanguage: (ComicLanguage) -> Unit,
    onClearFilters: () -> Unit,
    onApplyAdvancedFilters: (AdvancedSearchFilters, ComicLanguage) -> Unit,
    onResetAdvancedFilters: () -> Unit,
    onApplyDateRange: (String?, String?) -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    onToggleWatchLater: (MediaItem) -> Unit,
    onSaveBrowsePosition: (workId: String, throughPage: Int) -> Unit,
    modifier: Modifier = Modifier,
    onSelectStartupDefaultSite: (SiteId?) -> Unit = {},
    onReorderPinnedSites: (List<SiteId>) -> Unit = {},
    onSetDynamicSiteSorting: (Boolean) -> Unit = {},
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
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val pullState = rememberPullToRefreshState()
    var showSiteSwitcher by rememberSaveable { mutableStateOf(false) }
    var activeSheet by rememberSaveable { mutableStateOf(ExploreSheetKind.NONE) }
    var actionTargetItem by remember { mutableStateOf<MediaItem?>(null) }
    var explorePane by rememberSaveable { mutableStateOf(ExplorePane.DISCOVERY) }

    androidx.compose.runtime.DisposableEffect(explorePane) {
        onRecommendationPaneVisibility(explorePane == ExplorePane.FOR_YOU)
        onDispose { onRecommendationPaneVisibility(false) }
    }

    val advancedFilters = uiState.filter.advancedFilters
    val advancedFilterCount = advancedFilters.activeFilterCount(
        language = if (uiState.supportsLanguageFilter) ComicLanguage.ALL else uiState.filter.language,
    )
    val hasDateFilter = !advancedFilters.publishedFrom.isNullOrBlank() ||
        !advancedFilters.publishedTo.isNullOrBlank()
    val dateChipLabel = if (hasDateFilter) {
        val fromLabel = advancedFilters.publishedFrom.orEmpty().ifBlank { "更早" }
        val toLabel = advancedFilters.publishedTo.orEmpty().ifBlank { "今天" }
        "$fromLabel ~ $toLabel"
    } else {
        "日期"
    }

    val activeSite = uiState.activeSite
    var dismissedLimitedNotice by rememberSaveable(activeSite?.id?.value.orEmpty()) { mutableStateOf(false) }

    val feedContent: @Composable () -> Unit = {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("browse_explore_screen"),
    ) {
        if (actionMessage != null) {
            BrowseActionMessageBanner(
                message = actionMessage,
                onDismiss = onDismissActionMessage,
            )
        }
        RavenTopBar(
            frosted = false,
            showBottomHairline = false,
            applyStatusBarsPadding = false,
            titleContent = {
                if (activeSite != null) {
                    Box(modifier = Modifier.testTag("site_switcher_pill")) {
                        RavenSiteSwitcherPill(
                            site = activeSite,
                            onClick = { showSiteSwitcher = true },
                        )
                    }
                }
            },
            actions = {
                if (onToggleSafeCoverMode != null) {
                    BossKeyTopBarButton(
                        safeCoverMode = safeCoverMode,
                        onToggle = onToggleSafeCoverMode,
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("explore_refresh_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        tint = colors.inkPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                IconButton(
                    onClick = onClearFilters,
                    enabled = uiState.hasActiveFilter,
                    modifier = Modifier.testTag("explore_reset_filters_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = "重置筛选",
                        tint = if (uiState.hasActiveFilter) colors.inkPrimary else colors.inkTertiary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            },
        )

        if (activeSite != null) {
            // Single-row compact filter bar
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.canvas)
                    .padding(vertical = 2.dp)
                    .testTag("explore_filter_bar"),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (uiState.availableSections.isNotEmpty()) {
                    item(key = "filter_category") {
                        val sectionLabel = uiState.selectedSectionSpec?.title
                            ?: uiState.requestedSectionSpec?.title
                            ?: "分类"
                        RavenFilterChip(
                            label = sectionLabel,
                            selected = uiState.selectedSectionSpec != null,
                            leadingIcon = Icons.Outlined.Category,
                            onClick = { activeSheet = ExploreSheetKind.CATEGORY },
                            modifier = Modifier.testTag("explore_category_chip"),
                        )
                    }
                }

                if (uiState.availableSorts.size > 1) {
                    item(key = "filter_sort") {
                        val sortSelected = uiState.filter.sort != FeedSort.DEFAULT
                        val sortLabel = if (sortSelected) {
                            uiState.filter.sort.displayLabel(uiState.effectiveMediaKind)
                        } else {
                            "排序"
                        }
                        RavenFilterChip(
                            label = sortLabel,
                            selected = sortSelected,
                            leadingIcon = Icons.AutoMirrored.Rounded.Sort,
                            onClick = { activeSheet = ExploreSheetKind.SORT },
                            modifier = Modifier.testTag("explore_sort_chip"),
                        )
                    }
                }

                if (uiState.supportsAdvancedFilters) {
                    item(key = "filter_advanced") {
                        RavenFilterChip(
                            label = if (advancedFilterCount > 0) "高级 · $advancedFilterCount" else "高级",
                            selected = advancedFilterCount > 0,
                            leadingIcon = Icons.Outlined.Tune,
                            onClick = { activeSheet = ExploreSheetKind.ADVANCED },
                            modifier = Modifier.testTag("explore_advanced_chip"),
                        )
                    }
                }

                item(key = "filter_date") {
                    RavenFilterChip(
                        label = dateChipLabel,
                        selected = hasDateFilter,
                        leadingIcon = Icons.Outlined.DateRange,
                        onClick = { activeSheet = ExploreSheetKind.DATE },
                        modifier = Modifier.testTag("explore_date_chip"),
                    )
                }

                if (uiState.supportsLanguageFilter) {
                    item(key = "filter_language") {
                        val langSelected = uiState.filter.language != ComicLanguage.ALL
                        RavenFilterChip(
                            label = if (langSelected) uiState.filter.language.displayLabel() else "语言",
                            selected = langSelected,
                            leadingIcon = Icons.Outlined.Translate,
                            onClick = { activeSheet = ExploreSheetKind.LANGUAGE },
                            modifier = Modifier.testTag("explore_language_chip"),
                        )
                    }
                }

                if (uiState.directorySections.isNotEmpty()) {
                    item(key = "filter_directory") {
                        RavenFilterChip(
                            label = "目录索引",
                            selected = false,
                            leadingIcon = Icons.Outlined.FolderOpen,
                            onClick = {
                                if (uiState.directorySections.size == 1) {
                                    navigator.openSiteDirectory(
                                        siteId = activeSite.id,
                                        section = uiState.directorySections.first().id,
                                    )
                                } else {
                                    activeSheet = ExploreSheetKind.DIRECTORY
                                }
                            },
                            modifier = Modifier.testTag("explore_directory_chip"),
                        )
                    }
                }
            }

            val motionReduced = LocalMotionReduced.current
            AnimatedVisibility(
                visible = uiState.activeFilterSummary.isNotEmpty(),
                enter = if (motionReduced) {
                    EnterTransition.None
                } else {
                    expandVertically(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)) +
                        fadeIn(tween(140, easing = RavenMotion.HarmonyDecelerationEasing))
                },
                exit = if (motionReduced) {
                    ExitTransition.None
                } else {
                    shrinkVertically(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) +
                        fadeOut(tween(110, easing = RavenMotion.HarmonyDecelerationEasing))
                },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag("explore_active_filter_summary"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(
                            count = uiState.activeFilterSummary.size,
                            key = { index -> "filter_${index}_${uiState.activeFilterSummary[index]}" },
                        ) { index ->
                            RavenStatusPill(
                                text = uiState.activeFilterSummary[index],
                                tone = RavenStatusTone.ACCENT,
                            )
                        }
                    }

                    RavenTextButton(
                        text = "重置",
                        onClick = onClearFilters,
                        modifier = Modifier.testTag("explore_clear_filters_button"),
                        size = RavenButtonSize.Small,
                        tone = RavenTextButtonTone.Neutral,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        leadingIcon = Icons.Rounded.Close,
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

            if (uiState.showLimitedTagBlockNotice && !dismissedLimitedNotice) {
                LimitedTagBlockNoticeBanner(
                    onDismiss = { dismissedLimitedNotice = true },
                )
            }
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
            val exploreStage = when {
                activeSite == null -> "no_site"
                uiState.authGateRequired -> "auth"
                uiState.isLoading && uiState.items.isEmpty() -> "loading"
                uiState.errorMessage != null && uiState.items.isEmpty() -> "error"
                uiState.items.isEmpty() -> "empty"
                uiState.effectiveMediaKind == MediaKind.VIDEO -> "video"
                else -> "gallery"
            }
            RavenContentCrossfade(targetState = exploreStage) { stage ->
                when (stage) {
                    "no_site" -> {
                        RavenEmptyState(
                            title = "暂无可用站点",
                            message = "未检测到已注册站点。",
                        )
                    }
                    "auth" -> {
                        val site = activeSite ?: return@RavenContentCrossfade
                        BrowseAuthGateCard(
                            site = site,
                            detailMessage = uiState.errorMessage,
                            onOpenAccount = { navigator.openSiteAccount(site.id) },
                            onRefreshStatus = onRefresh,
                        )
                    }
                    "loading" -> {
                        ExploreLoadingGrid(isVideo = uiState.effectiveMediaKind == MediaKind.VIDEO)
                    }
                    "error" -> {
                        val canVerifyChallenge = activeSite?.let {
                            com.raven.app.core.model.SiteCapability.CHALLENGE_VERIFICATION in it.capabilities
                        } == true
                        RavenErrorState(
                            message = uiState.errorMessage ?: "加载失败",
                            onRetry = onRefresh,
                            secondaryActionLabel = when {
                                canVerifyChallenge -> "打开安全验证"
                                uiState.hasActiveFilter -> "重置筛选"
                                else -> null
                            },
                            onSecondaryActionClick = when {
                                canVerifyChallenge -> activeSite?.let { site -> { navigator.openSiteChallenge(site.id) } }
                                uiState.hasActiveFilter -> onClearFilters
                                else -> null
                            },
                        )
                    }
                    "empty" -> {
                        if (uiState.filteredOutCount > 0 && uiState.hasMore) {
                            FilteredEmptyWithMoreState(
                                filteredOutCount = uiState.filteredOutCount,
                                isLoadingMore = uiState.isLoadingMore,
                                onLoadNextPage = onLoadNextPage,
                                onManageBlockedTerms = activeSite?.let { site ->
                                    { navigator.openBlockedTerms(site.id) }
                                },
                            )
                        } else {
                            RavenEmptyState(
                                title = "暂无匹配内容",
                                message = "可尝试切换分类、排序或清除当前筛选条件。",
                                actionLabel = if (uiState.hasActiveFilter) "重置筛选" else "重新加载",
                                onActionClick = if (uiState.hasActiveFilter) onClearFilters else onRefresh,
                            )
                        }
                    }
                    "video" -> {
                        val site = activeSite ?: return@RavenContentCrossfade
                        ExploreVideoGrid(
                            items = uiState.items,
                            watchProgressMap = uiState.watchProgressMap,
                            isLoadingMore = uiState.isLoadingMore,
                            paginationError = uiState.paginationErrorMessage,
                            hasMore = uiState.hasMore,
                            currentPage = uiState.currentPage,
                            onItemClick = navigator::openMedia,
                            onItemLongClick = { actionTargetItem = it },
                            onLoadNextPage = onLoadNextPage,
                            onSaveBrowsePosition = onSaveBrowsePosition,
                            scrollResetKey = site.id to uiState.filter,
                        )
                    }
                    else -> {
                        val site = activeSite ?: return@RavenContentCrossfade
                        ExploreGalleryGrid(
                            siteId = site.id,
                            items = uiState.items,
                            readingProgressMap = uiState.readingProgressMap,
                            isLoadingMore = uiState.isLoadingMore,
                            paginationError = uiState.paginationErrorMessage,
                            hasMore = uiState.hasMore,
                            currentPage = uiState.currentPage,
                            onItemClick = navigator::openMedia,
                            onItemLongClick = { actionTargetItem = it },
                            onLoadNextPage = onLoadNextPage,
                            onSaveBrowsePosition = onSaveBrowsePosition,
                            scrollResetKey = site.id to uiState.filter,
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
    }

    RavenListDetailLayout(
        modifier = modifier,
        listPane = {
            val orderedSites = remember(uiState.allSites, uiState.pinnedSiteIds) {
                val sitesById = uiState.allSites.associateBy { it.id }
                val pinnedSites = uiState.pinnedSiteIds.mapNotNull(sitesById::get)
                (pinnedSites + uiState.allSites).distinctBy { it.id }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .testTag("explore_site_list"),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item(key = "sites_title") { RavenSectionHeader(title = "探索站点") }
                items(orderedSites, key = { it.id.value }) { site ->
                    RavenListDetailItem(
                        label = site.displayName,
                        selected = site.id == activeSite?.id,
                        onClick = { onSelectSite(site.id) },
                    )
                }
            }
        },
    ) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            RavenSegmentedTabs(
                items = ExplorePane.entries,
                selectedItem = explorePane,
                labelProvider = ExplorePane::label,
                onItemSelected = { explorePane = it },
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("explore_pane_tabs"),
            )
            Box(modifier = Modifier.weight(1f)) {
                when (explorePane) {
                    ExplorePane.DISCOVERY -> feedContent()
                    ExplorePane.FOR_YOU -> ExploreRecommendationSection(
                        uiState = recommendations,
                        onOpenMedia = onOpenRecommendation,
                        onRefresh = onRefreshRecommendations,
                        onAdjustTag = onAdjustRecommendationTag,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    if (showSiteSwitcher && activeSite != null) {
        SiteSwitcherSheet(
            sites = uiState.allSites,
            activeSiteId = activeSite.id,
            pinnedSiteIds = uiState.pinnedSiteIds,
            siteOpenCounts = uiState.siteOpenCounts,
            startupDefaultSiteId = uiState.startupDefaultSiteId,
            dynamicSiteSorting = uiState.dynamicSiteSorting,
            onDynamicSiteSortingChange = onSetDynamicSiteSorting,
            onReorderPinnedSites = onReorderPinnedSites,
            onSelectStartupDefaultSite = onSelectStartupDefaultSite,
            onSelectSite = onSelectSite,
            onTogglePinSite = onTogglePinSite,
            onDismissRequest = { showSiteSwitcher = false },
            safeCoverMode = safeCoverMode,
            onToggleSafeCoverMode = onToggleSafeCoverMode,
        )
    }

    when (activeSheet) {
        ExploreSheetKind.CATEGORY -> {
            RavenBottomSheet(
                onDismissRequest = { activeSheet = ExploreSheetKind.NONE },
                title = "选择分类 / 分区",
                subtitle = activeSite?.displayName,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    RavenGroupedSection {
                        val isDefault = uiState.selectedSectionSpec == null
                        RavenGroupedRow(
                            title = uiState.requestedSectionSpec?.let { "默认（${it.title}）" } ?: "默认全部",
                            trailingContent = if (isDefault) {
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
                                onSelectSection(null)
                                activeSheet = ExploreSheetKind.NONE
                            },
                        )
                        uiState.availableSections.forEach { spec ->
                            RavenGroupedDivider()
                            val selected = uiState.selectedSectionSpec?.id == spec.id
                            RavenGroupedRow(
                                title = spec.title,
                                subtitle = spec.subtitle.ifBlank { null },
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
                                    onSelectSection(spec)
                                    activeSheet = ExploreSheetKind.NONE
                                },
                            )
                        }
                    }
                }
            }
        }
        ExploreSheetKind.SORT -> {
            RavenBottomSheet(
                onDismissRequest = { activeSheet = ExploreSheetKind.NONE },
                title = "排序方式",
            ) {
                RavenGroupedSection {
                    uiState.availableSorts.forEachIndexed { idx, sort ->
                        if (idx > 0) RavenGroupedDivider()
                        val selected = uiState.filter.sort == sort ||
                            (uiState.filter.sort == FeedSort.DEFAULT && idx == 0)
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
                                activeSheet = ExploreSheetKind.NONE
                            },
                        )
                    }
                }
            }
        }
        ExploreSheetKind.LANGUAGE -> {
            RavenBottomSheet(
                onDismissRequest = { activeSheet = ExploreSheetKind.NONE },
                title = "语言筛选",
                subtitle = "同时会同步为该站点默认语言偏好",
            ) {
                RavenGroupedSection {
                    ComicLanguage.entries.forEachIndexed { idx, lang ->
                        if (idx > 0) RavenGroupedDivider()
                        val selected = uiState.filter.language == lang
                        RavenGroupedRow(
                            title = lang.displayLabel(),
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
                                onSelectLanguage(lang)
                                activeSheet = ExploreSheetKind.NONE
                            },
                        )
                    }
                }
            }
        }
        ExploreSheetKind.ADVANCED -> {
            if (activeSite != null) {
                AdvancedSearchFilterSheet(
                    site = activeSite,
                    supportedFilters = uiState.supportedFilters,
                    supportsExcludeTags = AdvancedFilterField.EXCLUDE_TAGS in uiState.supportedFilters,
                    supportsLanguageFilter = uiState.supportsLanguageFilter,
                    initialFilters = uiState.filter.advancedFilters,
                    initialLanguage = uiState.filter.language,
                    onApply = onApplyAdvancedFilters,
                    onReset = onResetAdvancedFilters,
                    onDismiss = { activeSheet = ExploreSheetKind.NONE },
                )
            }
        }
        ExploreSheetKind.DATE -> {
            SearchDateRangeSheet(
                initialFrom = uiState.filter.advancedFilters.publishedFrom,
                initialTo = uiState.filter.advancedFilters.publishedTo,
                onApply = onApplyDateRange,
                onDismiss = { activeSheet = ExploreSheetKind.NONE },
            )
        }
        ExploreSheetKind.DIRECTORY -> {
            if (activeSite != null) {
                RavenBottomSheet(
                    onDismissRequest = { activeSheet = ExploreSheetKind.NONE },
                    title = "目录索引",
                    subtitle = "浏览 ${activeSite.displayName} 的分类、标签、作者与角色目录",
                ) {
                    RavenGroupedSection {
                        uiState.directorySections.forEachIndexed { idx, spec ->
                            if (idx > 0) RavenGroupedDivider()
                            RavenGroupedRow(
                                title = spec.title,
                                subtitle = spec.subtitle.ifBlank { null },
                                showChevron = true,
                                onClick = {
                                    activeSheet = ExploreSheetKind.NONE
                                    navigator.openSiteDirectory(activeSite.id, spec.id)
                                },
                            )
                        }
                    }
                }
            }
        }
        ExploreSheetKind.NONE -> Unit
    }

    MediaCardActionAndShelfHost(
        targetItem = actionTargetItem,
        watchLaterKeys = uiState.watchLaterKeys,
        shelves = shelves,
        selectedShelfIds = selectedShelfIds,
        onInspectShelfTarget = onInspectShelfTarget,
        onDismiss = { actionTargetItem = null },
        onOpen = { navigator.openMedia(it) },
        onToggleWatchLater = onToggleWatchLater,
        onToggleShelfMembership = onToggleShelfMembership,
        onCreateShelfAndAdd = onCreateShelfAndAdd,
        onSearchSimilar = { slug -> navigator.openSearch(initialQuery = slug, crossSite = false) },
        favoriteKeys = favoriteKeys,
        onToggleFavorite = onToggleFavorite,
        downloadStateByKey = downloadStates,
        onDownload = onDownloadMedia,
    )
}
