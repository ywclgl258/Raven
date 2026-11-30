package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenLanguageBar
import com.raven.app.core.designsystem.component.RavenPullToRefreshBox
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle
import com.raven.app.core.model.SiteDescriptor
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/** 漫画/连载漫画/写真/音声全比例瀑布流首页：自适应列宽、置顶续读与多本继续阅读。 */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryMasonryHome(
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    onOpenSiteSwitcher: () -> Unit,
    onSelectLanguage: (ComicLanguage) -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    onDismissTutorial: () -> Unit,
    onSaveBrowsePosition: (String, Int, String) -> Unit,
    onDismissRestoredPosition: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val gridState = key(activeSite.id, uiState.comicLanguage) { rememberLazyStaggeredGridState() }
    val coroutineScope = rememberCoroutineScope()
    val restoredHost = snackbarHostState
    var showQuickPrefsSheet by rememberSaveable { mutableStateOf(false) }
    var isRestoringPosition by remember(activeSite.id, uiState.comicLanguage) { mutableStateOf(false) }
    var dismissedLimitedNotice by rememberSaveable(activeSite.id.value) { mutableStateOf(false) }
    val aspectRatioCache = remember(activeSite.id) { mutableStateMapOf<String, Float>() }
    val showSiteSwitchCard = uiState.showSiteSwitchTutorial && !uiState.showHomeTutorial
    val showLimitedNotice = uiState.showLimitedTagBlockNotice && !dismissedLimitedNotice

    // Collapsible language bar state driven by vertical scroll direction; reset when switching language
    var languageBarVisible by remember(activeSite.id, uiState.comicLanguage) { mutableStateOf(true) }

    LaunchedEffect(gridState, uiState.supportsLanguageFilter, activeSite.id, uiState.comicLanguage) {
        if (!uiState.supportsLanguageFilter) return@LaunchedEffect
        var previousIndex = 0
        var previousOffset = 0
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                if (index == 0 && offset < 24) {
                    languageBarVisible = true
                } else {
                    val scrollingDown = index > previousIndex ||
                        (index == previousIndex && offset > previousOffset + 18)
                    val scrollingUp = index < previousIndex ||
                        (index == previousIndex && offset < previousOffset - 18)
                    if (scrollingDown) languageBarVisible = false
                    else if (scrollingUp) languageBarVisible = true
                }
                previousIndex = index
                previousOffset = offset
            }
    }

    // Infinite scroll trigger. Suppressed while a pagination error is showing so the failed page is
    // not re-requested on every recomposition arrow; only the footer retry button requests again.
    LaunchedEffect(gridState, uiState.hasMore, uiState.isLoadingMore, uiState.paginationErrorMessage, uiState.primaryItems.size) {
        snapshotFlow {
            val total = gridState.layoutInfo.totalItemsCount
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (uiState.hasMore && !uiState.isLoadingMore && uiState.paginationErrorMessage == null) {
                    onLoadNextPage()
                }
            }
    }

    // Browse position persistence.
    // Masonry uses `primaryItems` as its only media items, but the grid is offset by the resume
    // card, the continue-reading shelf and the restored-anchor banner which are all full-span items.
    // Reading the visible item key keeps the saved anchor aligned with the actual work.
    val currentGalleryItems by rememberUpdatedState(uiState.primaryItems)
    val currentGalleryPage by rememberUpdatedState(uiState.currentPage)
    val currentGalleryHasMore by rememberUpdatedState(uiState.hasMore)
    val currentGalleryIsLoadingMore by rememberUpdatedState(uiState.isLoadingMore)
    val currentGalleryPaginationError by rememberUpdatedState(uiState.paginationErrorMessage)
    val currentGalleryRestored by rememberUpdatedState(uiState.restoredPosition)
    val currentShowSiteSwitch by rememberUpdatedState(showSiteSwitchCard)
    val currentShowLimitedNotice by rememberUpdatedState(showLimitedNotice)
    val currentHasResume by rememberUpdatedState(uiState.resumeReading != null)
    val currentHasAdditionalReading by rememberUpdatedState(uiState.continueReading.size > 1)
    LaunchedEffect(gridState, activeSite.id, uiState.comicLanguage) {
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo
                .firstNotNullOfOrNull { info -> (info.key as? String)?.takeIf { it.isNotEmpty() } }
        }
            .distinctUntilChanged()
            .collect { itemKey ->
                if (itemKey == null || isRestoringPosition) return@collect
                if (currentGalleryRestored != null && currentGalleryPage <= 1) return@collect
                val anchor = currentGalleryItems.firstOrNull { it.compositeKey == itemKey } ?: return@collect
                onSaveBrowsePosition(anchor.id, currentGalleryPage, "")
            }
    }

    val density = LocalDensity.current
    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val fallbackTopBarHeightDp = statusBarTopDp + 60.dp
    val fallbackLanguageBarHeightDp = 44.dp
    var measuredTopBarHeightPx by remember(density) { mutableIntStateOf(0) }
    var measuredLanguageBarHeightPx by remember(activeSite.id, uiState.supportsLanguageFilter, density) {
        mutableIntStateOf(0)
    }
    val topBarHeightDp = if (measuredTopBarHeightPx > 0) {
        with(density) { measuredTopBarHeightPx.toDp() }
    } else {
        fallbackTopBarHeightDp
    }
    val languageBarReservedHeightDp = if (!uiState.supportsLanguageFilter) {
        0.dp
    } else if (measuredLanguageBarHeightPx > 0) {
        with(density) { measuredLanguageBarHeightPx.toDp() }
    } else {
        fallbackLanguageBarHeightDp
    }
    val topChromeReservedHeightDp = topBarHeightDp + languageBarReservedHeightDp

    val galleryStage = when {
        uiState.authGateRequired -> HomeStreamStage.AUTH_GATE
        uiState.isLoading && uiState.primaryItems.isEmpty() -> HomeStreamStage.LOADING
        uiState.errorMessage != null && uiState.primaryItems.isEmpty() -> HomeStreamStage.ERROR
        uiState.primaryItems.isEmpty() -> HomeStreamStage.EMPTY
        else -> HomeStreamStage.CONTENT
    }
    val scrollFraction by rememberRavenTopBarScrollFraction(gridState, thresholdDp = 56.dp)
    val effectiveScrollFraction = if (galleryStage == HomeStreamStage.CONTENT) scrollFraction else 0f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        RavenPullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = onRefresh,
            applyStatusBarsPadding = false,
            indicatorTopPadding = topChromeReservedHeightDp,
            modifier = Modifier.fillMaxSize(),
        ) {
            RavenContentCrossfade(
                targetState = galleryStage,
                modifier = Modifier.fillMaxSize(),
                label = "galleryHomeStageCrossfade",
            ) { stage ->
                when (stage) {
                    HomeStreamStage.AUTH_GATE -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = topChromeReservedHeightDp),
                        ) {
                            BrowseAuthGateCard(
                                site = activeSite,
                                detailMessage = uiState.errorMessage,
                                onOpenAccount = { navigator.openSiteAccount(activeSite.id) },
                                onRefreshStatus = onRefresh,
                            )
                        }
                    }
                    HomeStreamStage.LOADING -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = topChromeReservedHeightDp),
                        ) {
                            GalleryMasonrySkeleton()
                        }
                    }
                    HomeStreamStage.ERROR -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = topChromeReservedHeightDp),
                        ) {
                            val canVerifyChallenge = com.raven.app.core.model.SiteCapability.CHALLENGE_VERIFICATION in activeSite.capabilities
                            RavenErrorState(
                                message = uiState.errorMessage.orEmpty(),
                                onRetry = onRefresh,
                                secondaryActionLabel = when {
                                    canVerifyChallenge -> "打开安全验证"
                                    activeSite.networkProfile.requiresAuthGate -> "前往登录"
                                    else -> null
                                },
                                onSecondaryActionClick = when {
                                    canVerifyChallenge -> { { navigator.openSiteChallenge(activeSite.id) } }
                                    activeSite.networkProfile.requiresAuthGate -> { { navigator.openSiteAccount(activeSite.id) } }
                                    else -> null
                                },
                            )
                        }
                    }
                    HomeStreamStage.EMPTY -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = topChromeReservedHeightDp),
                        ) {
                            if (uiState.filteredOutCount > 0 && uiState.hasMore) {
                                FilteredEmptyWithMoreState(
                                    filteredOutCount = uiState.filteredOutCount,
                                    isLoadingMore = uiState.isLoadingMore,
                                    onLoadNextPage = onLoadNextPage,
                                    onManageBlockedTerms = { navigator.openBlockedTerms(activeSite.id) },
                                )
                            } else {
                                RavenEmptyState(
                                    title = "暂无作品",
                                    message = if (uiState.supportsLanguageFilter) {
                                        "当前语言或屏蔽词条件下暂无内容，可切换语言或下拉刷新。"
                                    } else {
                                        "当前筛选或屏蔽词条件下暂无内容，可下拉刷新。"
                                    },
                                    actionLabel = "重新加载",
                                    onActionClick = onRefresh,
                                )
                            }
                        }
                    }
                    HomeStreamStage.CONTENT -> {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val columns = computeGalleryGridColumns(maxWidth.value.toInt())

                        LazyVerticalStaggeredGrid(
                            state = gridState,
                            columns = StaggeredGridCells.Fixed(columns),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = topChromeReservedHeightDp + 10.dp,
                                bottom = 28.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalItemSpacing = 12.dp,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("gallery_masonry_grid"),
                        ) {
                            if (showSiteSwitchCard) {
                                item(
                                    key = "gallery_site_switch_tutorial",
                                    span = StaggeredGridItemSpan.FullLine,
                                ) {
                                    SiteSwitchTutorialCard(
                                        siteCount = uiState.allSites.size,
                                        onOpenSwitcher = onOpenSiteSwitcher,
                                        onDismiss = onDismissTutorial,
                                    )
                                }
                            }

                            if (showLimitedNotice) {
                                item(
                                    key = "gallery_limited_tag_notice",
                                    span = StaggeredGridItemSpan.FullLine,
                                ) {
                                    LimitedTagBlockNoticeBanner(
                                        onDismiss = { dismissedLimitedNotice = true },
                                    )
                                }
                            }
                            val resume = uiState.resumeReading
                            if (resume != null) {
                                item(
                                    key = "gallery_resume_card_${resume.compositeKey}",
                                    span = StaggeredGridItemSpan.FullLine,
                                ) {
                                    CompactResumeReadingCard(
                                        progress = resume,
                                        onResumeClick = {
                                            navigator.openReader(
                                                siteId = resume.siteId,
                                                mediaId = resume.mediaId,
                                                url = resume.url,
                                                startPage = resume.currentPage.coerceAtLeast(1),
                                            )
                                        },
                                    )
                                }
                            }

                            val additionalReading = if (resume != null) {
                                uiState.continueReading.drop(1)
                            } else {
                                emptyList()
                            }
                            if (additionalReading.isNotEmpty()) {
                                item(
                                    key = "gallery_continue_reading_shelf",
                                    span = StaggeredGridItemSpan.FullLine,
                                ) {
                                    RavenHorizontalShelf(
                                        title = "继续阅读",
                                        subtitle = "更多未读完的作品",
                                        actionLabel = "历史记录",
                                        onActionClick = navigator::openHistory,
                                        modifier = Modifier.testTag("home_continue_reading_shelf"),
                                    ) {
                                        items(
                                            items = additionalReading,
                                            key = { "cr_${it.siteId.value}:${it.workId}" },
                                        ) { progress ->
                                            val workTitle = progress.workTitle
                                            val chapterTitle = progress.title.takeIf {
                                                (progress.seriesId != null || progress.workId != progress.mediaId) &&
                                                    it.isNotBlank() && it != workTitle
                                            }
                                            val readingItem = MediaItem(
                                                siteId = progress.siteId,
                                                id = progress.mediaId,
                                                url = progress.url,
                                                kind = progress.kind,
                                                title = workTitle,
                                                coverUrl = progress.coverUrl,
                                                pageCount = progress.totalPages,
                                            )
                                            val badge = chapterTitle ?: progress.kind.displayLabel()
                                            RavenGalleryCard(
                                                item = readingItem,
                                                onClick = {
                                                    navigator.openReader(
                                                        siteId = progress.siteId,
                                                        mediaId = progress.mediaId,
                                                        url = progress.url,
                                                        startPage = progress.currentPage.coerceAtLeast(1),
                                                    )
                                                },
                                                onLongClick = { onItemLongClick(readingItem) },
                                                aspectRatioOverride = 0.72f,
                                                progressFraction = progress.progressFraction,
                                                badgeText = badge,
                                                modifier = Modifier.width(148.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            val restoredPos = uiState.restoredPosition
                            if (restoredPos != null) {
                                item(
                                    key = "gallery_restored_anchor",
                                    span = StaggeredGridItemSpan.FullLine,
                                ) {
                                    RestoredAnchorBanner(
                                        throughPage = restoredPos.throughPage,
                                        onJump = {
                                            val scope = coroutineScope
                                            val host = restoredHost
                                            if (!isRestoringPosition) {
                                                isRestoringPosition = true
                                                scope.launch {
                                                    try {
                                                        jumpToSavedWork(
                                                            targetId = restoredPos.workId,
                                                            readItems = { currentGalleryItems },
                                                            hasMore = { currentGalleryHasMore },
                                                            isLoadingMore = { currentGalleryIsLoadingMore },
                                                            paginationError = { currentGalleryPaginationError },
                                                            onLoadNextPage = onLoadNextPage,
                                                            onFound = { itemIndex ->
                                                                val headerCount = (if (currentShowSiteSwitch) 1 else 0) +
                                                                    (if (currentShowLimitedNotice) 1 else 0) +
                                                                    (if (currentHasResume) 1 else 0) +
                                                                    (if (currentHasAdditionalReading) 1 else 0) +
                                                                    (if (currentGalleryRestored != null) 1 else 0)
                                                                scope.launch { gridState.animateScrollToItem(headerCount + itemIndex) }
                                                            },
                                                            host = host,
                                                        )
                                                    } finally {
                                                        isRestoringPosition = false
                                                    }
                                                }
                                            }
                                        },
                                        onDismiss = onDismissRestoredPosition,
                                    )
                                }
                            }

                            items(
                                items = uiState.primaryItems,
                                key = { it.compositeKey },
                            ) { item ->
                                RavenGalleryCard(
                                    item = item,
                                    onClick = { navigator.openMedia(item) },
                                    onLongClick = { onItemLongClick(item) },
                                    aspectRatioOverride = aspectRatioCache[item.compositeKey],
                                    onAspectRatioResolved = { ratio ->
                                        recordBoundedAspectRatio(aspectRatioCache, item.compositeKey, ratio)
                                    },
                                    progressFraction = if (item.kind.isAudio) {
                                        uiState.watchProgressMap[item.id]
                                    } else {
                                        uiState.readingProgressMap[item.id]
                                    },
                                    badgeText = item.language?.takeIf { it.isNotBlank() }
                                        ?: item.extra["badge"]?.takeIf { it.isNotBlank() },
                                )
                            }

                            item(
                                key = "gallery_pagination_footer",
                                span = StaggeredGridItemSpan.FullLine,
                            ) {
                                BrowsePaginationFooter(
                                    isLoadingMore = uiState.isLoadingMore,
                                    errorMessage = uiState.paginationErrorMessage,
                                    hasMore = uiState.hasMore,
                                    onRetry = onLoadNextPage,
                                )
                            }
                        }

                        RavenScrollToTopButton(
                            staggeredGridState = gridState,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 18.dp, bottom = 22.dp),
                        )
                    }
                    }
                }
            }
            BrowseRefreshFeedback(
                errorMessage = uiState.errorMessage.takeUnless { uiState.primaryItems.isEmpty() || uiState.authGateRequired },
                onRetry = onRefresh,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // Floating frosted top bar and collapsible language strip overlaying the masonry grid
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
        ) {
            RavenTopBar(
                frostedFraction = effectiveScrollFraction,
                showBottomHairline = !uiState.supportsLanguageFilter || !languageBarVisible,
                titleContent = {
                    Box(modifier = Modifier.testTag("site_switcher_pill")) {
                        RavenSiteSwitcherPill(
                            site = activeSite,
                            frosted = false,
                            onClick = onOpenSiteSwitcher,
                        )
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
                        onClick = {
                            feedback.perform(RavenFeedbackEffect.TAP)
                            showQuickPrefsSheet = true
                        },
                        modifier = Modifier.testTag("home_site_functions_button"),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.Tune,
                            contentDescription = "站点快捷偏好",
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            feedback.perform(RavenFeedbackEffect.TAP)
                            navigator.openSearch()
                        },
                        modifier = Modifier.testTag("home_search_button"),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.Search,
                            contentDescription = "搜索",
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                modifier = Modifier.onSizeChanged { size ->
                    if (size.height > 0) {
                        measuredTopBarHeightPx = size.height
                    }
                },
            )

            if (uiState.supportsLanguageFilter) {
                RavenLanguageBar(
                    selected = uiState.comicLanguage,
                    onSelected = onSelectLanguage,
                    visible = languageBarVisible,
                    modifier = Modifier
                        .onSizeChanged { size ->
                            if (languageBarVisible && size.height > measuredLanguageBarHeightPx) {
                                measuredLanguageBarHeightPx = size.height
                            }
                        }
                        .testTag("home_language_bar"),
                )
            }
        }
    }

    if (showQuickPrefsSheet) {
        SiteQuickPrefsSheetHost(
            siteId = activeSite.id,
            navigator = navigator,
            onDismiss = { showQuickPrefsSheet = false },
        )
    }
}
